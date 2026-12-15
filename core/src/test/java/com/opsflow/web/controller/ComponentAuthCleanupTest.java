package com.opsflow.web.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.api.dto.ComponentDTO;
import com.opsflow.api.dto.CredentialDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.service.CredentialService;
import com.opsflow.support.MockInjector;
import com.opsflow.support.MybatisTableInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 改认证方式时，旧的认证字段（尤其是密钥）不能残留在 auth_config 里 */
class ComponentAuthCleanupTest {

    /** 组件更新用了 LambdaUpdateWrapper，要先有 Component 的 lambda 缓存，不能依赖别的测试类先跑 */
    @BeforeAll
    static void initTableInfo() {
        MybatisTableInfo.init(Component.class);
    }

    private final ObjectMapper objectMapper = new ObjectMapper();
    private ComponentController controller;
    private ComponentMapper mapper;
    private Component stored;

    @BeforeEach
    void setUp() {
        controller = MockInjector.inject(new ComponentController());
        mapper = MockInjector.field(controller, "componentMapper");
        stored = new Component();
        stored.setId(2L);
        stored.setName("harbor");
        stored.setType("harbor");
        stored.setUrl("https://harbor.example.com");
        stored.setAuthType("username_password");
        stored.setAuthConfig("{\"username\":\"admin\",\"password\":\"old\",\"token\":\"leftover\"}");
        when(mapper.selectById(2L)).thenReturn(stored);
    }

    private Map<String, String> storedConfig() throws Exception {
        if (stored.getAuthConfig() == null) {
            return null;
        }
        return objectMapper.readValue(stored.getAuthConfig(), new TypeReference<Map<String, String>>() {});
    }

    private static ComponentDTO request(String authType, String... kv) {
        ComponentDTO r = new ComponentDTO();
        r.setAuthType(authType);
        if (kv.length > 0) {
            Map<String, String> auth = new HashMap<>();
            for (int i = 0; i < kv.length; i += 2) {
                auth.put(kv[i], kv[i + 1]);
            }
            r.setAuthConfig(auth);
        }
        return r;
    }

    @Test
    void switchingToNoneClearsAuthConfig() throws Exception {
        controller.updateComponent(2L, request("none"));
        assertEquals("none", stored.getAuthType());
        assertNull(storedConfig(), "改成无需认证后不能留旧密码");
        assertNull(stored.getCredentialId());
    }

    @Test
    void switchingTypeKeepsOnlyKeysOfNewType() throws Exception {
        controller.updateComponent(2L, request("token", "token", "new-token", "password", "stale"));
        Map<String, String> config = storedConfig();
        assertEquals("new-token", config.get("token"));
        assertEquals(1, config.size(), "只保留 token 类型的字段: " + config);
    }

    @Test
    void sameTypeDropsKeysNotBelongingToType() throws Exception {
        controller.updateComponent(2L, request("username_password", "username", "admin", "password", ""));
        Map<String, String> config = storedConfig();
        assertEquals("old", config.get("password"), "密码留空沿用旧值");
        assertEquals("admin", config.get("username"));
        assertEquals(2, config.size(), "token 不属于账号密码类型，应清掉: " + config);
    }

    @Test
    void sameTypeWithoutAuthConfigKeepsOldSecrets() throws Exception {
        ComponentDTO rename = request("username_password");
        rename.setName("harbor-2");
        controller.updateComponent(2L, rename);
        Map<String, String> config = storedConfig();
        assertEquals("old", config.get("password"), "只改名称时沿用原认证");
        assertEquals("harbor-2", stored.getName());
    }

    @Test
    void switchingTypeWithoutAuthConfigRequiresNewFields() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> controller.updateComponent(2L, request("token")));
        assertEquals("Token不能为空", e.getMessage());
        verify(mapper, never()).updateById(any(Component.class));
    }

    @Test
    void unknownAuthTypeIsRejected() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> controller.updateComponent(2L, request("magic")));
        assertEquals("不支持的认证类型: magic", e.getMessage());
        verify(mapper, never()).updateById(any(Component.class));
    }

    @Test
    void switchingToKeychainClearsManualConfig() throws Exception {
        CredentialService credentialService = MockInjector.field(controller, "credentialService");
        CredentialDTO credential = new CredentialDTO();
        credential.setId(5L);
        credential.setStatus(1);
        credential.setCredentialType("token");
        when(credentialService.getById(5L)).thenReturn(credential);

        ComponentDTO r = new ComponentDTO();
        r.setCredentialId(5L);
        controller.updateComponent(2L, r);
        assertEquals(Long.valueOf(5L), stored.getCredentialId());
        assertNull(storedConfig());
    }

    @Test
    void createWithNoneStoresNoAuthConfig() throws Exception {
        ComponentDTO r = request("none", "password", "should-not-be-kept");
        r.setName("registry");
        r.setType("registry_v2");
        r.setUrl("https://registry.example.com");
        controller.createComponent(r);
        org.mockito.ArgumentCaptor<Component> captor = org.mockito.ArgumentCaptor.forClass(Component.class);
        verify(mapper).insert(captor.capture());
        assertEquals("none", captor.getValue().getAuthType());
        assertNull(captor.getValue().getAuthConfig());
    }
}
