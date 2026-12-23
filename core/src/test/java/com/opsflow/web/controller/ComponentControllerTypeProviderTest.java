package com.opsflow.web.controller;

import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.service.ComponentAuthQueryService;
import com.opsflow.spi.ComponentTypeProvider;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 组件「检测」的扩展点：扩展注册的组件类型（ComponentTypeProvider）由各自实现检测，
 * 没有注册的类型照旧走核心内置逻辑（社区版没有实现，行为不变）。
 */
class ComponentControllerTypeProviderTest {

    private static final String AUTH_REQUIRED = "组件认证配置不能为空，请关联凭据或填写认证信息";

    private ComponentController controller;
    private ComponentMapper componentMapper;
    private ComponentAuthQueryService authQueryService;

    /** 记录调用的假实现 */
    private static final class FakeProvider implements ComponentTypeProvider {
        private final String type;
        private final boolean requiresAuth;
        private final List<Component> calls = new ArrayList<>();
        private RuntimeException failure;

        FakeProvider(String type, boolean requiresAuth) {
            this.type = type;
            this.requiresAuth = requiresAuth;
        }

        @Override
        public String type() {
            return type;
        }

        @Override
        public String displayName() {
            return "假类型";
        }

        @Override
        public boolean requiresAuth() {
            return requiresAuth;
        }

        @Override
        public Map<String, Object> testConnection(Component component) {
            calls.add(component);
            if (failure != null) {
                throw failure;
            }
            Map<String, Object> result = new HashMap<>();
            result.put("success", true);
            result.put("message", "来自扩展的检测结果");
            return result;
        }
    }

    @BeforeEach
    void setUp() {
        controller = MockInjector.inject(new ComponentController());
        componentMapper = MockInjector.field(controller, "componentMapper");
        authQueryService = MockInjector.field(controller, "componentAuthQueryService");
    }

    private void givenComponent(String type, boolean hasAuth) {
        Component component = new Component();
        component.setId(7L);
        component.setType(type);
        component.setUrl("http://127.0.0.1:8848");
        when(componentMapper.selectById(7L)).thenReturn(component);
        when(authQueryService.hasAuth(any())).thenReturn(hasAuth);
    }

    private Map<String, Object> test() {
        return controller.testComponent(7L, true);
    }

    @Test
    void registeredTypeIsTestedByItsProvider() {
        FakeProvider nacos = new FakeProvider("nacos", true);
        controller.setTypeProviders(Collections.singletonList(nacos));
        givenComponent("nacos", true);

        Map<String, Object> result = test();

        assertEquals(1, nacos.calls.size());
        assertEquals(Boolean.TRUE, result.get("success"));
        assertEquals("来自扩展的检测结果", result.get("message"));
    }

    @Test
    void typeIsMatchedIgnoringCaseAndSpaces() {
        FakeProvider nacos = new FakeProvider(" Nacos", true);
        controller.setTypeProviders(Collections.singletonList(nacos));
        givenComponent("NACOS ", true);

        assertEquals(Boolean.TRUE, test().get("success"));
        assertEquals(1, nacos.calls.size());
    }

    @Test
    void providerNotRequiringAuthIsCalledWithoutCredentials() {
        FakeProvider nacos = new FakeProvider("nacos", false);
        controller.setTypeProviders(Collections.singletonList(nacos));
        givenComponent("nacos", false);

        assertEquals(Boolean.TRUE, test().get("success"));
        assertEquals(1, nacos.calls.size());
    }

    @Test
    void providerRequiringAuthWithoutCredentialsIsNotCalled() {
        FakeProvider apollo = new FakeProvider("apollo", true);
        controller.setTypeProviders(Collections.singletonList(apollo));
        givenComponent("apollo", false);

        Map<String, Object> result = test();

        assertEquals(Boolean.FALSE, result.get("success"));
        assertEquals(AUTH_REQUIRED, result.get("message"));
        assertTrue(apollo.calls.isEmpty());
    }

    @Test
    void providerExceptionBecomesFailedResult() {
        FakeProvider nacos = new FakeProvider("nacos", false);
        nacos.failure = new IllegalStateException("连接超时");
        controller.setTypeProviders(Collections.singletonList(nacos));
        givenComponent("nacos", false);

        Map<String, Object> result = test();

        assertEquals(Boolean.FALSE, result.get("success"));
        assertTrue(String.valueOf(result.get("message")).contains("连接超时"), String.valueOf(result.get("message")));
    }

    @Test
    void unregisteredTypeKeepsBuiltInBehaviour() {
        // 社区版没有任何实现：和以前一样，先查凭据，再报不支持
        controller.setTypeProviders(null);
        givenComponent("nacos", false);
        Map<String, Object> noAuth = test();
        assertEquals(Boolean.FALSE, noAuth.get("success"));
        assertEquals(AUTH_REQUIRED, noAuth.get("message"));

        givenComponent("nacos", true);
        Map<String, Object> unsupported = test();
        assertEquals(Boolean.FALSE, unsupported.get("success"));
        assertEquals("暂不支持该组件类型的连接测试: nacos", unsupported.get("message"));
    }

    @Test
    void builtInTypesAreNotRoutedToOtherProviders() {
        FakeProvider nacos = new FakeProvider("nacos", false);
        controller.setTypeProviders(Collections.singletonList(nacos));
        givenComponent("gitlab", false);

        Map<String, Object> result = test();

        assertEquals(AUTH_REQUIRED, result.get("message"));
        assertTrue(nacos.calls.isEmpty());
    }
}
