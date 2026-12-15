package com.opsflow.web.controller;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.Update;
import com.opsflow.api.dto.ComponentDTO;
import com.opsflow.api.dto.CredentialDTO;
import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.service.CredentialService;
import com.opsflow.support.MockInjector;
import com.opsflow.support.MybatisTableInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 清空认证要真的写进库：updateById 默认跳过值为 null 的字段，
 * 所以改成 none、钥匙串和手填互相切换时，auth_config / credential_id 必须在 UPDATE 里显式写 NULL。
 */
class ComponentAuthNullUpdateTest {

    private static final Pattern SET_ITEM = Pattern.compile("(\\w+)=#\\{ew\\.paramNameValuePairs\\.(\\w+)}");

    private ComponentController controller;
    private ComponentMapper mapper;
    private CredentialService credentialService;
    private Component stored;

    @BeforeAll
    static void initTableInfo() {
        MybatisTableInfo.init(Component.class);
    }

    @BeforeEach
    void setUp() {
        controller = MockInjector.inject(new ComponentController());
        mapper = MockInjector.field(controller, "componentMapper");
        credentialService = MockInjector.field(controller, "credentialService");
        CredentialDTO credential = new CredentialDTO();
        credential.setId(5L);
        credential.setStatus(1);
        credential.setCredentialType("token");
        when(credentialService.getById(5L)).thenReturn(credential);

        stored = new Component();
        stored.setId(2L);
        stored.setName("github");
        stored.setType("github");
        stored.setUrl("https://github.com");
        when(mapper.selectById(2L)).thenReturn(stored);
    }

    private void storedManual() {
        stored.setAuthType("token");
        stored.setAuthConfig("{\"token\":\"old-token\"}");
        stored.setCredentialId(null);
    }

    private void storedKeychain() {
        stored.setAuthType("token");
        stored.setAuthConfig(null);
        stored.setCredentialId(5L);
    }

    /** 本次 UPDATE 语句里显式写入的列（列名 → 值）；没有这类 UPDATE 时返回空 */
    private Map<String, Object> explicitSets() {
        ArgumentCaptor<Wrapper<Component>> captor = ArgumentCaptor.forClass(Wrapper.class);
        try {
            verify(mapper).update(any(Component.class), captor.capture());
        } catch (AssertionError e) {
            return new HashMap<>();
        }
        Wrapper<Component> wrapper = captor.getValue();
        Map<String, Object> result = new HashMap<>();
        @SuppressWarnings("unchecked")
        Map<String, Object> params = ((com.baomidou.mybatisplus.core.conditions.AbstractWrapper<Component, ?, ?>) wrapper)
                .getParamNameValuePairs();
        Matcher m = SET_ITEM.matcher(((Update<?, ?>) wrapper).getSqlSet());
        while (m.find()) {
            result.put(m.group(1), params.get(m.group(2)));
        }
        return result;
    }

    private static ComponentDTO toNone() {
        ComponentDTO r = new ComponentDTO();
        r.setAuthType("none");
        return r;
    }

    private static ComponentDTO toManualToken() {
        ComponentDTO r = new ComponentDTO();
        r.setAuthType("token");
        Map<String, String> auth = new HashMap<>();
        auth.put("token", "new-token");
        r.setAuthConfig(auth);
        return r;
    }

    private static ComponentDTO toKeychain() {
        ComponentDTO r = new ComponentDTO();
        r.setCredentialId(5L);
        return r;
    }

    @Test
    void manualToNoneWritesNullAuthConfigAndCredential() {
        storedManual();
        controller.updateComponent(2L, toNone());
        Map<String, Object> sets = explicitSets();
        assertTrue(sets.containsKey("auth_config"), "auth_config 要显式写 NULL: " + sets);
        assertNull(sets.get("auth_config"));
        assertTrue(sets.containsKey("credential_id"), "credential_id 要显式写 NULL: " + sets);
        assertNull(sets.get("credential_id"));
        verify(mapper, never()).updateById(any(Component.class));
    }

    @Test
    void manualToKeychainWritesNullAuthConfig() {
        storedManual();
        controller.updateComponent(2L, toKeychain());
        Map<String, Object> sets = explicitSets();
        assertTrue(sets.containsKey("auth_config"), "旧的手填 token 要清掉: " + sets);
        assertNull(sets.get("auth_config"));
        assertFalse(sets.containsKey("credential_id"), "凭据 ID 走实体字段写入，不能被清: " + sets);
        assertEquals(Long.valueOf(5L), stored.getCredentialId());
    }

    @Test
    void keychainToManualWritesNullCredential() {
        storedKeychain();
        controller.updateComponent(2L, toManualToken());
        Map<String, Object> sets = explicitSets();
        assertTrue(sets.containsKey("credential_id"), "改回手填后不能还用凭据: " + sets);
        assertNull(sets.get("credential_id"));
        assertFalse(sets.containsKey("auth_config"), "新填的 token 走实体字段（加密）写入，不能被清: " + sets);
        assertTrue(stored.getAuthConfig().contains("new-token"));
    }

    @Test
    void keychainToNoneWritesBothNull() {
        storedKeychain();
        controller.updateComponent(2L, toNone());
        Map<String, Object> sets = explicitSets();
        assertTrue(sets.containsKey("auth_config") && sets.containsKey("credential_id"), sets.toString());
        assertNull(sets.get("auth_config"));
        assertNull(sets.get("credential_id"));
    }

    @Test
    void manualUnchangedDoesNotClearAuthConfig() {
        storedManual();
        ComponentDTO rename = new ComponentDTO();
        rename.setName("github-2");
        rename.setAuthType("token");
        controller.updateComponent(2L, rename);
        Map<String, Object> sets = explicitSets();
        assertFalse(sets.containsKey("auth_config"), "只改名称时不能清 token: " + sets);
        assertTrue(stored.getAuthConfig().contains("old-token"));
    }
}
