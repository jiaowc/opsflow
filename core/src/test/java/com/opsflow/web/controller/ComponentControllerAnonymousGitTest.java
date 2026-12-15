package com.opsflow.web.controller;

import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.service.ComponentAuthQueryService;
import com.opsflow.support.MockInjector;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 组件「检测」：GitHub / GitLab 组件选了「无需认证」（auth_type=none）时按匿名访问检测，
 * 和取分支一致（取分支没有凭据时也是匿名请求），不再报「认证配置不能为空」。
 */
class ComponentControllerAnonymousGitTest {

    private static final String AUTH_REQUIRED = "组件认证配置不能为空，请关联凭据或填写认证信息";

    private ComponentController controller;
    private ComponentMapper componentMapper;
    private ComponentAuthQueryService authQueryService;
    private HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private volatile int status = 200;

    @BeforeEach
    void setUp() throws Exception {
        controller = MockInjector.inject(new ComponentController());
        componentMapper = MockInjector.field(controller, "componentMapper");
        authQueryService = MockInjector.field(controller, "componentAuthQueryService");
        controller.setTypeProviders(null);

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            String privateToken = exchange.getRequestHeaders().getFirst("PRIVATE-TOKEN");
            requests.add(exchange.getRequestURI().getPath()
                    + " auth=" + auth + " private-token=" + privateToken);
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private void givenComponent(String type, String authType) {
        Component component = new Component();
        component.setId(7L);
        component.setType(type);
        component.setUrl(baseUrl());
        component.setAuthType(authType);
        when(componentMapper.selectById(7L)).thenReturn(component);
        when(authQueryService.hasAuth(any())).thenReturn(false);
        when(authQueryService.resolveAuthType(any())).thenReturn(authType);
        when(authQueryService.resolveAuthConfig(any())).thenReturn(Collections.emptyMap());
    }

    private Map<String, Object> test() {
        return controller.testComponent(7L, true);
    }

    @Test
    void githubWithoutAuthIsTestedAnonymously() {
        givenComponent("github", "none");

        Map<String, Object> result = test();

        assertEquals(Boolean.TRUE, result.get("success"), String.valueOf(result));
        assertTrue(String.valueOf(result.get("message")).contains("匿名"), String.valueOf(result.get("message")));
        assertEquals(1, requests.size(), requests.toString());
        assertEquals("/api/v3/meta auth=null private-token=null", requests.get(0));
    }

    @Test
    void gitlabWithoutAuthIsTestedAnonymously() {
        givenComponent("gitlab", "none");

        Map<String, Object> result = test();

        assertEquals(Boolean.TRUE, result.get("success"), String.valueOf(result));
        assertTrue(String.valueOf(result.get("message")).contains("匿名"), String.valueOf(result.get("message")));
        assertEquals(1, requests.size(), requests.toString());
        assertEquals("/api/v4/projects auth=null private-token=null", requests.get(0));
    }

    @Test
    void anonymousAccessRejectedTellsUserToConfigureCredentials() {
        status = 401;
        givenComponent("gitlab", "none");

        Map<String, Object> result = test();

        assertEquals(Boolean.FALSE, result.get("success"));
        String message = String.valueOf(result.get("message"));
        assertTrue(message.contains("不允许匿名访问") && message.contains("401"), message);
    }

    @Test
    void githubAnonymousForbiddenMentionsRateLimit() {
        status = 403;
        givenComponent("github", "none");

        Map<String, Object> result = test();

        assertEquals(Boolean.FALSE, result.get("success"));
        String message = String.valueOf(result.get("message"));
        assertTrue(message.contains("403") && message.contains("限流"), message);
    }

    @Test
    void authNotConfiguredAtAllStillRequiresAuth() {
        // 没选「无需认证」、也没填认证信息：保持原来的提示，不偷偷改成匿名检测
        givenComponent("github", null);

        Map<String, Object> result = test();

        assertEquals(Boolean.FALSE, result.get("success"));
        assertEquals(AUTH_REQUIRED, result.get("message"));
        assertTrue(requests.isEmpty(), requests.toString());
    }

    @Test
    void otherBuiltInTypesWithoutAuthStillRequireAuth() {
        // Nexus 检测要登录才能调接口，「无需认证」不放开
        givenComponent("nexus", "none");

        Map<String, Object> result = test();

        assertEquals(AUTH_REQUIRED, result.get("message"));
        assertTrue(requests.isEmpty(), requests.toString());
    }
}
