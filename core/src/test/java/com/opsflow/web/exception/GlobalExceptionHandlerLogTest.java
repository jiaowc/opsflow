package com.opsflow.web.exception;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * 4xx 日志统一：每个调用方错误只记一行 WARN，格式为
 * 「类别: 详情（请求方法 请求路径[，位置 类.方法(文件:行)]）」，不带堆栈、不记 ERROR，
 * 请求路径不带查询串（避免把 token 之类的参数写进日志）。
 */
class GlobalExceptionHandlerLogTest {

    private MockMvc mvc;
    private Logger handlerLogger;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new GlobalExceptionHandlerAcceptTest.ProbeController())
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

    /** 复用 Accept 测试的触发请求，只取 4xx */
    static Stream<GlobalExceptionHandlerAcceptTest.Case> clientErrors() {
        return GlobalExceptionHandlerAcceptTest.CASES.stream().filter(c -> c.status < 500);
    }

    private ILoggingEvent onlyWarn(String where) {
        assertFalse(logs.list.stream().anyMatch(e -> e.getLevel() == Level.ERROR), "不应记 ERROR: " + where + " " + logs.list);
        List<ILoggingEvent> warns = logs.list.stream().filter(e -> e.getLevel() == Level.WARN).collect(Collectors.toList());
        assertEquals(1, warns.size(), "应只记一行 WARN: " + where + " " + logs.list);
        assertNull(warns.get(0).getThrowableProxy(), "WARN 不应带堆栈: " + where);
        return warns.get(0);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("clientErrors")
    void clientErrorLogsOneWarnWithRequest(GlobalExceptionHandlerAcceptTest.Case c) throws Exception {
        MockHttpServletRequest request = mvc.perform(c.request.get()).andReturn().getRequest();
        String expected = request.getMethod() + " " + request.getRequestURI();
        ILoggingEvent warn = onlyWarn(c.name);
        assertTrue(warn.getFormattedMessage().contains("（" + expected),
                c.name + " 的 WARN 应带请求方法和路径「" + expected + "」: " + warn.getFormattedMessage());
    }

    @Test
    void notAcceptableLogsOneWarnWithRequest() throws Exception {
        mvc.perform(get("/api/p/map").header("Accept", "application/xml"));
        ILoggingEvent warn = onlyWarn("406");
        assertTrue(warn.getFormattedMessage().contains("（GET /api/p/map"), warn.getFormattedMessage());
    }

    @Test
    void queryStringIsNotLogged() throws Exception {
        mvc.perform(get("/api/p/business").queryParam("token", "s3cr3t-value"));
        ILoggingEvent warn = onlyWarn("业务错误带查询串");
        assertTrue(warn.getFormattedMessage().contains("（GET /api/p/business"), warn.getFormattedMessage());
        assertFalse(warn.getFormattedMessage().contains("s3cr3t-value"), "日志不应带查询串: " + warn.getFormattedMessage());
    }

    @Test
    void businessErrorLogsThrowSite() throws Exception {
        mvc.perform(get("/api/p/business"));
        ILoggingEvent warn = onlyWarn("业务错误");
        assertTrue(warn.getFormattedMessage().startsWith("业务错误: 业务不允许（GET /api/p/business，位置 "),
                warn.getFormattedMessage());
        assertTrue(warn.getFormattedMessage().contains("ProbeController.business"), warn.getFormattedMessage());
    }

    @Test
    void typeMismatchLogsParameterNameOnly() throws Exception {
        mvc.perform(get("/api/p/type/abc"));
        ILoggingEvent warn = onlyWarn("类型不匹配");
        assertEquals("参数错误: 参数 id 格式不正确（GET /api/p/type/abc）", warn.getFormattedMessage());
    }

    @Test
    void missingParameterLogsName() throws Exception {
        mvc.perform(get("/api/p/param"));
        ILoggingEvent warn = onlyWarn("缺参数");
        assertEquals("参数错误: 缺少必填参数: name（GET /api/p/param）", warn.getFormattedMessage());
    }
}
