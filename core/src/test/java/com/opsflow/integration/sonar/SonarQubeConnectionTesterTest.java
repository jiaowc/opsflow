package com.opsflow.integration.sonar;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SonarQube 组件「检测」：先看 /api/system/status 是否 UP，再用 Token 调 /api/authentication/validate；
 * 组件选了无需认证时只检测服务可用。
 */
class SonarQubeConnectionTesterTest {

    private HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private volatile String statusBody = "{\"id\":\"x\",\"version\":\"10.6\",\"status\":\"UP\"}";
    private volatile int statusCode = 200;
    private volatile String validateBody = "{\"valid\":true}";

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(path + " auth=" + exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body;
            int code;
            if (path.endsWith("/api/system/status")) {
                code = statusCode;
                body = statusBody.getBytes(StandardCharsets.UTF_8);
            } else if (path.endsWith("/api/authentication/validate")) {
                code = 200;
                body = validateBody.getBytes(StandardCharsets.UTF_8);
            } else {
                code = 404;
                body = "{}".getBytes(StandardCharsets.UTF_8);
            }
            exchange.sendResponseHeaders(code, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    @Test
    void upAndValidToken() {
        Map<String, Object> r = new SonarQubeConnectionTester().test(url(), "squ_abc");
        assertEquals(true, r.get("success"), String.valueOf(r.get("message")));
        assertTrue(String.valueOf(r.get("message")).contains("10.6"), String.valueOf(r.get("message")));
        String basic = "Basic " + Base64.getEncoder().encodeToString("squ_abc:".getBytes(StandardCharsets.UTF_8));
        assertEquals("/api/system/status auth=null", requests.get(0), "状态接口不带凭据");
        assertEquals("/api/authentication/validate auth=" + basic, requests.get(1));
    }

    @Test
    void invalidToken() {
        validateBody = "{\"valid\":false}";
        Map<String, Object> r = new SonarQubeConnectionTester().test(url(), "squ_bad");
        assertEquals(false, r.get("success"));
        assertTrue(String.valueOf(r.get("message")).contains("Token 无效"), String.valueOf(r.get("message")));
        assertFalse(String.valueOf(r.get("message")).contains("squ_bad"));
    }

    @Test
    void notUpYet() {
        statusBody = "{\"status\":\"STARTING\"}";
        Map<String, Object> r = new SonarQubeConnectionTester().test(url(), "squ_abc");
        assertEquals(false, r.get("success"));
        assertTrue(String.valueOf(r.get("message")).contains("STARTING"), String.valueOf(r.get("message")));
        assertEquals(1, requests.size(), "服务没就绪就不校验 Token");
    }

    @Test
    void notSonarQube() {
        statusCode = 404;
        Map<String, Object> r = new SonarQubeConnectionTester().test(url(), null);
        assertEquals(false, r.get("success"));
        assertTrue(String.valueOf(r.get("message")).contains("HTTP 404"), String.valueOf(r.get("message")));
    }

    @Test
    void anonymousOnlyChecksStatus() {
        Map<String, Object> r = new SonarQubeConnectionTester().test(url(), null);
        assertEquals(true, r.get("success"), String.valueOf(r.get("message")));
        assertTrue(String.valueOf(r.get("message")).contains("未配置 Token"), String.valueOf(r.get("message")));
        assertEquals(1, requests.size());
    }

    @Test
    void badUrl() {
        Map<String, Object> r = new SonarQubeConnectionTester().test("ftp://x", null);
        assertEquals(false, r.get("success"));
        assertTrue(requests.isEmpty());
    }

    @Test
    void tokenResolution() {
        assertEquals("t1", SonarQubeAuth.resolveToken("token", Map.of("token", "t1", "password", "p")));
        assertEquals("k1", SonarQubeAuth.resolveToken("api_key", Map.of("apiKey", " k1 ")));
        assertEquals("p1", SonarQubeAuth.resolveToken("username_password", Map.of("username", "admin", "password", "p1")));
        assertEquals(null, SonarQubeAuth.resolveToken("none", Map.of("token", "t1")));
        assertEquals(null, SonarQubeAuth.resolveToken(null, Map.of()));
        assertEquals("http://s:9000/sonar", SonarQubeAuth.normalizeHostUrl(" http://s:9000/sonar// "));
        assertEquals(null, SonarQubeAuth.normalizeHostUrl("s:9000"));
    }
}
