package com.opsflow.web.controller;

import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.service.ComponentAuthQueryService;
import com.opsflow.support.MockInjector;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 通用 Git 组件（type=git）的「检测」：没有平台 API 可调，只检测地址能否访问；
 * 不要求配置凭据（公开仓库），也不把凭据发出去，凭据是否有效在服务里取分支时校验。
 */
class ComponentControllerGenericGitTest {

    private ComponentController controller;
    private ComponentMapper componentMapper;
    private ComponentAuthQueryService authQueryService;
    private HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile long delayMillis = 0;

    @BeforeEach
    void setUp() throws Exception {
        controller = MockInjector.inject(new ComponentController());
        componentMapper = MockInjector.field(controller, "componentMapper");
        authQueryService = MockInjector.field(controller, "componentAuthQueryService");
        controller.setTypeProviders(null);

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestURI().getPath()
                    + " auth=" + exchange.getRequestHeaders().getFirst("Authorization"));
            if (delayMillis > 0) {
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private void givenComponent(String url, String authType, boolean hasAuth) {
        Component component = new Component();
        component.setId(9L);
        component.setType("git");
        component.setUrl(url);
        component.setAuthType(authType);
        when(componentMapper.selectById(9L)).thenReturn(component);
        when(authQueryService.hasAuth(any())).thenReturn(hasAuth);
        when(authQueryService.resolveAuthType(any())).thenReturn(authType);
        when(authQueryService.resolveAuthConfig(any())).thenReturn(Collections.emptyMap());
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    void 无需认证时检测地址可达() {
        givenComponent(baseUrl() + "/", "none", false);

        Map<String, Object> result = controller.testComponent(9L, true);

        assertEquals(Boolean.TRUE, result.get("success"), String.valueOf(result));
        assertTrue(String.valueOf(result.get("message")).contains("地址可访问"), String.valueOf(result.get("message")));
        assertEquals(Collections.singletonList("/ auth=null"), requests);
    }

    @Test
    void 没选认证方式也只检测地址不报认证配置不能为空() {
        givenComponent(baseUrl(), null, false);

        Map<String, Object> result = controller.testComponent(9L, true);

        assertEquals(Boolean.TRUE, result.get("success"), String.valueOf(result));
    }

    @Test
    void 配了凭据也不发出凭据并提示在取分支时校验() {
        status = 401;
        givenComponent(baseUrl(), "username_password", true);

        Map<String, Object> result = controller.testComponent(9L, true);

        assertEquals(Boolean.TRUE, result.get("success"), "能收到 HTTP 响应（含 401）就算地址可达: " + result);
        String message = String.valueOf(result.get("message"));
        assertTrue(message.contains("取分支"), message);
        assertEquals(Collections.singletonList("/ auth=null"), requests);
    }

    @Test
    void 首页响应慢于普通组件的五秒读超时也算可达() {
        // GitCode 等站点首页首字节常要 3～5 秒，用组件通用的 5 秒读超时会时好时坏。
        // 正式是 5 秒 / 15 秒，这里按比例缩成 0.3 秒 / 3 秒，首页晚 0.6 秒应答，不用真等 6 秒
        ComponentController defaults = new ComponentController();
        assertEquals(5000, ReflectionTestUtils.getField(defaults, "readTimeoutMs"));
        assertEquals(15000, ReflectionTestUtils.getField(defaults, "genericGitReadTimeoutMs"));
        ReflectionTestUtils.setField(controller, "readTimeoutMs", 300);
        ReflectionTestUtils.setField(controller, "genericGitReadTimeoutMs", 3000);
        delayMillis = 600;
        givenComponent(baseUrl(), "none", false);

        Map<String, Object> result = controller.testComponent(9L, true);

        assertEquals(Boolean.TRUE, result.get("success"), String.valueOf(result));
    }

    @Test
    void 地址连不上时检测失败() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        givenComponent("http://127.0.0.1:" + closedPort, "none", false);

        Map<String, Object> result = controller.testComponent(9L, true);

        assertEquals(Boolean.FALSE, result.get("success"), String.valueOf(result));
        assertTrue(String.valueOf(result.get("message")).contains("无法访问"), String.valueOf(result.get("message")));
    }

    @Test
    void 地址不是http或https时检测失败() {
        givenComponent("git@gitee.com:org", "none", false);

        Map<String, Object> result = controller.testComponent(9L, true);

        assertEquals(Boolean.FALSE, result.get("success"), String.valueOf(result));
        assertTrue(String.valueOf(result.get("message")).contains("http"), String.valueOf(result.get("message")));
    }
}
