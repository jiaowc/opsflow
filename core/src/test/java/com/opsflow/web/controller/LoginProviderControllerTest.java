package com.opsflow.web.controller;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.integration.oidc.OidcClient;
import com.opsflow.integration.oidc.OidcException;
import com.opsflow.integration.oidc.OidcProviderService;
import com.opsflow.integration.oidc.OidcSettings;
import com.opsflow.web.security.GrantGuard;
import com.opsflow.web.security.RequiresPermission;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 「登录方式 → OIDC」的管理接口：权限 system:config；默认角色不能超出自己的权限；测试连接不写库 */
class LoginProviderControllerTest {

    private final OidcProviderService service = mock(OidcProviderService.class);
    private final OidcClient client = mock(OidcClient.class);
    private final GrantGuard grantGuard = mock(GrantGuard.class);
    private final LoginProviderController controller = new LoginProviderController();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(controller, "providerService", service);
        ReflectionTestUtils.setField(controller, "oidcClient", client);
        ReflectionTestUtils.setField(controller, "grantGuard", grantGuard);
    }

    @Test
    void 权限为system_config() {
        assertEquals("system:config", LoginProviderController.class.getAnnotation(RequiresPermission.class).value()[0]);
    }

    @Test
    void 新建前校验默认角色() {
        Map<String, Object> form = new HashMap<>();
        form.put("autoCreateRole", "ADMIN");
        doThrow(new BusinessException("不能分配超出自己权限的角色")).when(grantGuard).assertDefaultRoleAllowed("ADMIN", "VIEWER");
        assertThrows(BusinessException.class, () -> controller.create(form));
        verify(service, never()).create(anyMap());
    }

    @Test
    void 修改时按原来的默认角色比较() {
        OidcSettings saved = new OidcSettings();
        saved.setAutoCreateRole("DEVELOPER");
        when(service.load(3L)).thenReturn(saved);
        Map<String, Object> form = new HashMap<>();
        form.put("autoCreateRole", "OPS");
        controller.update(3L, form);
        verify(grantGuard).assertDefaultRoleAllowed("OPS", "DEVELOPER");
        verify(service).update(3L, form);
    }

    @Test
    void 测试连接_用表单合并已保存的密钥_成功失败都返回说明() throws Exception {
        OidcSettings merged = new OidcSettings();
        when(service.merge(eq(3L), anyMap())).thenReturn(merged);
        when(client.test(merged)).thenReturn("发现文档正常");
        Map<String, Object> form = new HashMap<>();
        form.put("id", 3);
        Map<String, Object> ok = controller.test(form);
        assertEquals(true, ok.get("success"));
        assertEquals("发现文档正常", ok.get("message"));

        when(client.test(merged)).thenThrow(new OidcException("读取发现文档失败：超时"));
        Map<String, Object> fail = controller.test(form);
        assertEquals(false, fail.get("success"));
        assertEquals("读取发现文档失败：超时", fail.get("message"));
    }

    @Test
    void 测试连接_新建时没有id() throws Exception {
        when(service.merge(isNull(), anyMap())).thenReturn(new OidcSettings());
        when(client.test(any())).thenReturn("ok");
        controller.test(new HashMap<>());
        verify(service).merge(isNull(), anyMap());
    }
}
