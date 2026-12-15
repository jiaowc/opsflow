package com.opsflow.web.exception;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * 接口返回值写成 JSON 失败（服务端问题）：返回 500 和通用说明，不把 Jackson 的原文
 * （「Could not write JSON: …」，含类名、字段路径）返回给调用方；日志记 ERROR 带堆栈。
 */
class GlobalExceptionHandlerNotWritableTest {

    public static class BrokenBean {
        public String getName() {
            throw new IllegalStateException("内部字段 secretField 取值失败");
        }
    }

    @RestController
    static class ProbeController {
        @GetMapping("/api/p/broken")
        public BrokenBean broken() {
            return new BrokenBean();
        }
    }

    private MockMvc mvc;
    private Logger handlerLogger;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new ProbeController())
                .setControllerAdvice(new GlobalExceptionHandler())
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

    @Test
    void notWritableIs500WithoutJacksonDetails() throws Exception {
        MvcResult result = mvc.perform(get("/api/p/broken").header("Accept", "application/json")).andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(500, result.getResponse().getStatus(), body);
        // 序列化失败前 Jackson 可能已写出半截内容（如「{}」），要清掉，正文只能是一个完整的错误 JSON
        assertTrue(body.startsWith("{\"error\""), "正文应只有错误 JSON: " + body);
        assertTrue(body.contains("\"error\":\"服务器错误\""), body);
        assertTrue(body.contains("\"message\":\"服务器处理响应时出错\""), body);
        assertFalse(body.contains("Could not write"), "不应回显 Jackson 原文: " + body);
        assertFalse(body.contains("BrokenBean") || body.contains("secretField"), "不应回显类名和字段: " + body);

        ILoggingEvent error = logs.list.stream().filter(e -> e.getLevel() == Level.ERROR).findFirst().orElse(null);
        assertNotNull(error, "应记 ERROR: " + logs.list);
        assertNotNull(error.getThrowableProxy(), "ERROR 应带堆栈");
    }
}
