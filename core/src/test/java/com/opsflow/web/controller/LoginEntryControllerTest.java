package com.opsflow.web.controller;

import com.opsflow.spi.LoginEntry;
import com.opsflow.spi.LoginEntryProvider;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 登录页的外部登录入口（GET /api/auth/login-entries，登录前可访问）：汇总核心和扩展提供的入口，按 order 排序；
 * 某个提供方出错不影响其他入口；只返回登录页需要的字段。
 */
class LoginEntryControllerTest {

    private static LoginEntryController controller(LoginEntryProvider... providers) {
        LoginEntryController c = new LoginEntryController();
        ReflectionTestUtils.setField(c, "providers", Arrays.asList(providers));
        return c;
    }

    @Test
    void 汇总各提供方的入口_按order排序() {
        LoginEntryProvider ext = () -> Arrays.asList(
                LoginEntry.of("wechatwork", "sso", "/api/auth/wechatwork/login", 200).labelKey("login.sso.wechatwork"),
                LoginEntry.of("feishu", "sso", "/api/auth/feishu/login", 100).labelKey("login.sso.feishu"));
        LoginEntryProvider core = () -> Collections.singletonList(
                LoginEntry.of("oidc:kc", "oidc", "/api/auth/oidc/kc/login", 10).label("公司统一登录"));
        List<Map<String, Object>> entries = controller(ext, core).entries();
        assertEquals(Arrays.asList("oidc:kc", "feishu", "wechatwork"),
                entries.stream().map(e -> e.get("id")).collect(Collectors.toList()));
        Map<String, Object> first = entries.get(0);
        assertEquals("oidc", first.get("type"));
        assertEquals("公司统一登录", first.get("label"));
        assertEquals("/api/auth/oidc/kc/login", first.get("loginUrl"));
        assertFalse(first.containsKey("labelKey"));
        assertEquals("login.sso.feishu", entries.get(1).get("labelKey"));
        assertFalse(entries.get(1).containsKey("label"));
    }

    @Test
    void 某个提供方出错时跳过它() {
        LoginEntryProvider broken = () -> {
            throw new IllegalStateException("boom");
        };
        LoginEntryProvider ok = () -> Collections.singletonList(
                LoginEntry.of("oidc:kc", "oidc", "/api/auth/oidc/kc/login", 10).label("统一登录"));
        assertEquals(1, controller(broken, ok).entries().size());
    }

    @Test
    void 没有提供方或都为空时返回空列表() {
        assertTrue(controller().entries().isEmpty());
        assertTrue(controller(Collections::emptyList, () -> null).entries().isEmpty());
    }

    @Test
    void 入口地址只允许站内的登录地址() {
        LoginEntryProvider bad = () -> Arrays.asList(
                LoginEntry.of("evil", "oidc", "https://evil.example/login", 1).label("x"),
                LoginEntry.of("evil2", "oidc", "//evil.example/api/auth/x/login", 2).label("x"),
                LoginEntry.of("ok", "oidc", "/api/auth/oidc/ok/login", 3).label("ok"));
        assertEquals(Collections.singletonList("ok"),
                controller(bad).entries().stream().map(e -> e.get("id")).collect(Collectors.toList()));
    }
}
