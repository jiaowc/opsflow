package com.opsflow.web.exception;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.web.servlet.MultipartProperties;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 调用方错误（4xx）：状态码正确、返回体统一为 {"error","message"} 且不回显框架英文原文，
 * 日志只记一行 WARN、不带堆栈，不记 ERROR。
 */
class GlobalExceptionHandlerClientErrorTest {

    @RestController
    static class ProbeController {
        @PostMapping(value = "/probe/json", consumes = MediaType.APPLICATION_JSON_VALUE)
        public Map<String, Object> json(@RequestBody Map<String, Object> body) {
            return body;
        }

        @GetMapping("/probe/map")
        public Map<String, Object> map() {
            return Collections.singletonMap("ok", true);
        }

        @PostMapping("/probe/too-large")
        public String tooLarge() {
            throw new MaxUploadSizeExceededException(2L * 1024 * 1024,
                    new IllegalStateException("org.apache.tomcat.util.http.fileupload.impl.SizeLimitExceededException"));
        }

        @PostMapping("/probe/bad-multipart")
        public String badMultipart() {
            throw new MultipartException("Failed to parse multipart servlet request",
                    new IllegalStateException("Stream ended unexpectedly"));
        }

        @PostMapping("/probe/illegal-argument")
        public String illegalArgument() {
            throw new IllegalArgumentException("组件名称不能为空");
        }
    }

    private GlobalExceptionHandler handler;
    private MockMvc mvc;
    private Logger handlerLogger;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        handler = new GlobalExceptionHandler();
        mvc = MockMvcBuilders.standaloneSetup(new ProbeController())
                .setControllerAdvice(handler)
                .build();
        handlerLogger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        logs = new ListAppender<>();
        logs.start();
        handlerLogger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        handlerLogger.detachAppender(logs);
    }

    private void assertOneWarnNoErrorNoStack() {
        assertFalse(logs.list.stream().anyMatch(e -> e.getLevel() == Level.ERROR), "不应记 ERROR: " + logs.list);
        List<ILoggingEvent> warns = logs.list.stream().filter(e -> e.getLevel() == Level.WARN).collect(Collectors.toList());
        assertTrue(warns.size() == 1, "应只记一行 WARN: " + logs.list);
        warns.forEach(e -> assertNull(e.getThrowableProxy(), "WARN 不应带堆栈: " + e));
    }

    // ---------- 415 ----------

    @Test
    void unsupportedContentTypeIs415WithAcceptHeader() throws Exception {
        mvc.perform(post("/probe/json").contentType(MediaType.TEXT_PLAIN).content("{}"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(header().string("Accept", containsString("application/json")))
                .andExpect(jsonPath("$.error").value("请求格式不支持"))
                .andExpect(jsonPath("$.message", allOf(containsString("text/plain"), containsString("application/json"))))
                .andExpect(jsonPath("$.message", not(containsString("not supported"))));
    }

    @Test
    void unsupportedContentTypeLogsOneWarn() throws Exception {
        mvc.perform(post("/probe/json").contentType(MediaType.TEXT_PLAIN).content("{}"));
        assertOneWarnNoErrorNoStack();
    }

    // ---------- 406 ----------

    @Test
    void notAcceptableIs406WithJsonBody() throws Exception {
        mvc.perform(get("/probe/map").accept(MediaType.APPLICATION_XML))
                .andExpect(status().isNotAcceptable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error").value("返回格式不支持"))
                .andExpect(jsonPath("$.message", containsString("application/json")));
    }

    @Test
    void notAcceptableLogsOneWarn() throws Exception {
        mvc.perform(get("/probe/map").accept(MediaType.APPLICATION_XML));
        assertOneWarnNoErrorNoStack();
    }

    // ---------- 413 / multipart ----------

    @Test
    void uploadTooLargeIs413WithoutContainerDetails() throws Exception {
        mvc.perform(post("/probe/too-large"))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.error").value("上传文件过大"))
                .andExpect(jsonPath("$.message", containsString("超过大小限制")))
                .andExpect(jsonPath("$.message", not(containsString("tomcat"))))
                .andExpect(jsonPath("$.message", not(containsString("nested exception"))));
    }

    @Test
    void uploadTooLargeMessageShowsConfiguredLimits() throws Exception {
        MultipartProperties props = new MultipartProperties();
        props.setMaxFileSize(DataSize.ofMegabytes(1));
        props.setMaxRequestSize(DataSize.ofMegabytes(2));
        ReflectionTestUtils.setField(handler, "multipartProperties", props);
        mvc.perform(post("/probe/too-large"))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.message", allOf(containsString("单个文件不超过 1MB"), containsString("整个请求不超过 2MB"))));
    }

    @Test
    void uploadTooLargeLogsOneWarn() throws Exception {
        mvc.perform(post("/probe/too-large"));
        assertOneWarnNoErrorNoStack();
    }

    @Test
    void malformedMultipartIs400() throws Exception {
        mvc.perform(post("/probe/bad-multipart"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("参数错误"))
                .andExpect(jsonPath("$.message").value("上传内容格式不正确"));
        assertOneWarnNoErrorNoStack();
    }

    // ---------- IllegalArgumentException ----------

    @Test
    void illegalArgumentStays400WithSameBody() throws Exception {
        mvc.perform(post("/probe/illegal-argument"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("参数错误"))
                .andExpect(jsonPath("$.message").value("组件名称不能为空"));
    }

    @Test
    void illegalArgumentLogsOneWarnWithThrowSite() throws Exception {
        mvc.perform(post("/probe/illegal-argument"));
        assertOneWarnNoErrorNoStack();
        ILoggingEvent warn = logs.list.stream().filter(e -> e.getLevel() == Level.WARN).findFirst().get();
        assertTrue(warn.getFormattedMessage().contains("组件名称不能为空"), warn.getFormattedMessage());
        assertTrue(warn.getFormattedMessage().contains("ProbeController.illegalArgument"),
                "WARN 应带抛出位置: " + warn.getFormattedMessage());
    }
}
