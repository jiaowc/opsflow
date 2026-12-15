package com.opsflow.integration.radius;

import com.opsflow.web.controller.RadiusController;
import com.opsflow.web.security.GrantGuard;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** /api/system/radius：读（不回共享密钥）、存（默认角色走 GrantGuard）、测试连接（逐台显示结果，不建号） */
class RadiusControllerTest {

    private FakeRadiusServer server;
    private RadiusController controller;
    private RadiusConfigService configService;
    private GrantGuard grantGuard;

    @BeforeAll
    static void key() {
        LoginFlowFixture.useTestKey(true);
    }

    @AfterAll
    static void resetKey() {
        LoginFlowFixture.useTestKey(false);
    }

    @BeforeEach
    void setUp() throws Exception {
        server = new FakeRadiusServer(LoginFlowFixture.SECRET).user("rita", "rita-pass");
        configService = new RadiusConfigService();
        ReflectionTestUtils.setField(configService, "systemConfigService", new InMemorySystemConfig());
        grantGuard = mock(GrantGuard.class);
        controller = new RadiusController();
        ReflectionTestUtils.setField(controller, "radiusConfigService", configService);
        ReflectionTestUtils.setField(controller, "radiusAuthenticator", new RadiusAuthenticator());
        ReflectionTestUtils.setField(controller, "grantGuard", grantGuard);
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    private Map<String, Object> form(String secret) {
        Map<String, Object> f = new HashMap<>();
        f.put("enabled", true);
        List<Map<String, Object>> servers = new ArrayList<>();
        servers.add(RadiusConfigServiceTest.server("127.0.0.1", server.port(), secret));
        f.put("servers", servers);
        f.put("timeoutMs", 500);
        f.put("retries", 0);
        return f;
    }

    @Test
    void saveChecksTheDefaultRoleAndNeverEchoesTheSecret() {
        Map<String, Object> f = form(LoginFlowFixture.SECRET);
        f.put("defaultRole", "DEVELOPER");
        Map<String, Object> view = controller.saveConfig(f);
        verify(grantGuard).assertDefaultRoleAllowed(eq("DEVELOPER"), eq("VIEWER"));
        assertFalse(view.toString().contains(LoginFlowFixture.SECRET));
        assertFalse(controller.getConfig().toString().contains(LoginFlowFixture.SECRET));
    }

    @Test
    void saveWithoutDefaultRoleDoesNotCheckIt() {
        controller.saveConfig(form(LoginFlowFixture.SECRET));
        verify(grantGuard, never()).assertDefaultRoleAllowed(any(), any());
    }

    @Test
    void testUsesUnsavedFormAndSavedSecret() {
        controller.saveConfig(form(LoginFlowFixture.SECRET));
        Map<String, Object> body = form(RadiusConfigService.SECRET_MASK);
        body.put("testUsername", "rita");
        body.put("testPassword", "rita-pass");

        Map<String, Object> r = controller.test(body);
        assertEquals(true, r.get("success"), String.valueOf(r));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> servers = (List<Map<String, Object>>) r.get("servers");
        assertEquals("ACCEPT", servers.get(0).get("outcome"));
        assertFalse(r.toString().contains("rita-pass"));
    }

    @Test
    void testWithWrongPasswordReportsReject() {
        Map<String, Object> body = form(LoginFlowFixture.SECRET);
        body.put("testUsername", "rita");
        body.put("testPassword", "nope");
        Map<String, Object> r = controller.test(body);
        assertEquals(false, r.get("success"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> servers = (List<Map<String, Object>>) r.get("servers");
        assertEquals("REJECT", servers.get(0).get("outcome"));
        assertTrue(String.valueOf(r.get("message")).length() > 0);
    }

    @Test
    void testWithoutAccountIsRefused() {
        Map<String, Object> r = controller.test(form(LoginFlowFixture.SECRET));
        assertEquals(false, r.get("success"));
        assertTrue(String.valueOf(r.get("message")).contains("测试账号"), String.valueOf(r));
        assertEquals(0, server.requests.get());
    }

    @Test
    void testWithInvalidFormExplainsTheProblem() {
        Map<String, Object> body = new HashMap<>(form(""));
        body.put("servers", Collections.emptyList());
        body.put("testUsername", "rita");
        body.put("testPassword", "rita-pass");
        Map<String, Object> r = controller.test(body);
        assertEquals(false, r.get("success"));
        assertTrue(String.valueOf(r.get("message")).contains("服务器"), String.valueOf(r));
    }
}
