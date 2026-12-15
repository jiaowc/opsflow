package com.opsflow.web.exception;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.opsflow.support.MockInjector;
import com.opsflow.web.controller.HealthController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 用接口不支持的方法请求：返回 405 + Allow 头，返回体沿用 {"error","message"}，日志只记一行 WARN。
 * 其他异常仍走原来的兜底（500）。
 */
class GlobalExceptionHandlerMethodNotAllowedTest {

    @RestController
    static class ProbeController {
        @GetMapping("/probe/runtime")
        public String runtime() {
            throw new IllegalStateException("boom");
        }

        @GetMapping("/probe/checked")
        public String checked() throws Exception {
            throw new Exception("checked boom");
        }
    }

    private MockMvc mvc;
    private Logger handlerLogger;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(MockInjector.inject(new HealthController()), new ProbeController())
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
    void deleteHealthIsMethodNotAllowedWithAllowHeader() throws Exception {
        mvc.perform(delete("/api/health"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", containsString("GET")))
                .andExpect(jsonPath("$.error").value("请求方法不支持"))
                .andExpect(jsonPath("$.message").value("接口不支持 DELETE 请求"));
    }

    @Test
    void methodNotAllowedLogsOneWarnWithoutStackTrace() throws Exception {
        mvc.perform(delete("/api/health"));
        assertFalse(logs.list.stream().anyMatch(e -> e.getLevel() == Level.ERROR), "不应记 ERROR: " + logs.list);
        assertTrue(logs.list.stream().anyMatch(e -> e.getLevel() == Level.WARN), "应记一行 WARN: " + logs.list);
        logs.list.forEach(e -> assertNull(e.getThrowableProxy(), "不应带堆栈: " + e));
    }

    @Test
    void runtimeExceptionStillServerError() throws Exception {
        mvc.perform(get("/probe/runtime"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("服务器错误"))
                .andExpect(jsonPath("$.message").value("boom"));
    }

    @Test
    void unknownCheckedExceptionStillUnknownError() throws Exception {
        mvc.perform(get("/probe/checked"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("未知错误"))
                .andExpect(jsonPath("$.message").value("checked boom"));
    }
}
