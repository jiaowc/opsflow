package com.opsflow.web.controller;

import com.opsflow.integration.oidc.OidcLoginService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 退出登录：OIDC 登录且身份源打开了「同时退出身份提供方」时，返回 redirect（IdP 的登出地址），前端跳过去；会话照样作废 */
class AuthControllerOidcLogoutTest {

    private final OidcLoginService oidc = mock(OidcLoginService.class);
    private final AuthController controller = new AuthController();

    AuthControllerOidcLogoutTest() {
        ReflectionTestUtils.setField(controller, "oidcLoginService", oidc);
    }

    @Test
    void OIDC登录时返回IdP登出地址_会话作废() {
        MockHttpSession session = new MockHttpSession();
        when(oidc.rpLogoutUrl(session)).thenReturn("https://sso.example.com/logout?id_token_hint=x");
        Map<String, Object> result = controller.logout(session);
        assertEquals(true, result.get("success"));
        assertEquals("https://sso.example.com/logout?id_token_hint=x", result.get("redirect"));
        assertTrue(session.isInvalid());
    }

    @Test
    void 不是OIDC登录时不带redirect() {
        MockHttpSession session = new MockHttpSession();
        Map<String, Object> result = controller.logout(session);
        assertFalse(result.containsKey("redirect"));
        assertTrue(session.isInvalid());
    }

    @Test
    void 取登出地址出错也照样退出() {
        MockHttpSession session = new MockHttpSession();
        when(oidc.rpLogoutUrl(session)).thenThrow(new IllegalStateException("boom"));
        Map<String, Object> result = controller.logout(session);
        assertEquals(true, result.get("success"));
        assertFalse(result.containsKey("redirect"));
        assertTrue(session.isInvalid());
    }
}
