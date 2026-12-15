package com.opsflow.web.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.opsflow.service.PipelineRunService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Git Webhook 拒绝请求（403/401/400）时记一行 WARN，带请求方法和路径；
 * 不记 secret、token 的值和请求体。状态码和响应不变。
 */
class GitWebhookControllerLogTest {

    private static final String SECRET = "webhook-s3cr3t";
    private static final String WRONG_TOKEN = "wrong-t0ken-value";

    private Logger controllerLogger;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        controllerLogger = (Logger) LoggerFactory.getLogger(GitWebhookController.class);
        logs = new ListAppender<>();
        logs.start();
        controllerLogger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        controllerLogger.detachAppender(logs);
    }

    private static MockMvc mvc(String secret) {
        GitWebhookController controller = new GitWebhookController();
        ReflectionTestUtils.setField(controller, "secret", secret);
        ReflectionTestUtils.setField(controller, "pipelineRunService", mock(PipelineRunService.class));
        return MockMvcBuilders.standaloneSetup(controller).build();
    }

    private static MockHttpServletRequestBuilder push(String body) {
        return post("/api/webhook/git").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private List<String> warns() {
        return logs.list.stream().filter(e -> e.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage).collect(Collectors.toList());
    }

    private String onlyWarn() {
        List<String> warns = warns();
        assertEquals(1, warns.size(), "应只记一行 WARN: " + warns);
        String line = warns.get(0);
        assertTrue(line.startsWith("Webhook 拒绝: "), line);
        assertTrue(line.contains("（POST /api/webhook/git"), "应带请求方法和路径: " + line);
        assertFalse(line.contains(SECRET), "不应记 secret: " + line);
        assertFalse(line.contains(WRONG_TOKEN), "不应记 token 值: " + line);
        return line;
    }

    @Test
    void secretNotConfiguredLogsWarn() throws Exception {
        mvc("").perform(push("{}")).andExpect(status().isForbidden());
        assertTrue(onlyWarn().contains("未配置 opsflow.webhook.secret"));
    }

    @Test
    void wrongTokenLogsWarnWithHeaderNameOnly() throws Exception {
        mvc(SECRET).perform(push("{\"ref\":\"refs/heads/main\"}").header("X-Gitlab-Token", WRONG_TOKEN))
                .andExpect(status().isUnauthorized());
        String line = onlyWarn();
        assertTrue(line.contains("校验失败"), line);
        assertTrue(line.contains("X-Gitlab-Token"), "应记收到的是哪个头: " + line);
    }

    @Test
    void missingSignatureLogsWarn() throws Exception {
        mvc(SECRET).perform(push("{}")).andExpect(status().isUnauthorized());
        assertTrue(onlyWarn().contains("没有签名头"));
    }

    @Test
    void invalidJsonLogsWarnWithoutBody() throws Exception {
        mvc(SECRET).perform(push("not-json-" + WRONG_TOKEN).header("X-Gitlab-Token", SECRET))
                .andExpect(status().isBadRequest());
        assertTrue(onlyWarn().contains("请求体不是合法 JSON"));
    }

    @Test
    void missingRepositoryLogsWarn() throws Exception {
        mvc(SECRET).perform(push("{\"ref\":\"refs/heads/main\",\"after\":\"abc\"}").header("X-Gitlab-Token", SECRET))
                .andExpect(status().isBadRequest());
        assertTrue(onlyWarn().contains("无法从请求中识别仓库地址"));
    }

    @Test
    void pingDoesNotWarn() throws Exception {
        mvc(SECRET).perform(push("{}").header("X-Gitlab-Token", SECRET).header("X-Gitlab-Event", "ping"))
                .andExpect(status().isOk());
        assertTrue(warns().isEmpty(), "ping 不应记 WARN: " + warns());
    }
}
