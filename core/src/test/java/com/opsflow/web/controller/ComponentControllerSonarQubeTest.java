package com.opsflow.web.controller;

import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.integration.sonar.SonarQubeConnectionTester;
import com.opsflow.service.ComponentAuthQueryService;
import com.opsflow.support.MockInjector;
import com.opsflow.web.security.RequiresPermission;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SonarQube 组件：「检测」交给 SonarQubeConnectionTester（允许无需认证）；
 * 组件下拉选项对有「流水线配置管理」权限的人开放，步骤定义里要选 SonarQube 组件。
 */
class ComponentControllerSonarQubeTest {

    private ComponentController controller;
    private ComponentMapper componentMapper;
    private ComponentAuthQueryService authQueryService;
    private SonarQubeConnectionTester tester;

    @BeforeEach
    void setUp() {
        controller = MockInjector.inject(new ComponentController());
        componentMapper = MockInjector.field(controller, "componentMapper");
        authQueryService = MockInjector.field(controller, "componentAuthQueryService");
        tester = MockInjector.field(controller, "sonarQubeConnectionTester");
        controller.setTypeProviders(null);
        Component component = new Component();
        component.setId(8L);
        component.setType("sonarqube");
        component.setUrl("http://sonar.example.com");
        when(componentMapper.selectById(8L)).thenReturn(component);
    }

    @Test
    void anonymousSonarQubeIsTestedWithoutToken() {
        when(authQueryService.hasAuth(any())).thenReturn(false);
        when(authQueryService.resolveAuthType(any())).thenReturn("none");
        when(authQueryService.resolveAuthConfig(any())).thenReturn(Collections.emptyMap());
        Map<String, Object> ok = new HashMap<>();
        ok.put("success", true);
        when(tester.test(any(), isNull())).thenReturn(ok);

        Map<String, Object> r = controller.testComponent(8L, true);

        assertEquals(true, r.get("success"), String.valueOf(r));
        verify(tester).test("http://sonar.example.com", null);
    }

    @Test
    void tokenIsPassedToTester() {
        when(authQueryService.hasAuth(any())).thenReturn(true);
        when(authQueryService.resolveAuthType(any())).thenReturn("token");
        Map<String, String> config = new HashMap<>();
        config.put("token", "squ_x");
        when(authQueryService.resolveAuthConfig(any())).thenReturn(config);
        Map<String, Object> ok = new HashMap<>();
        ok.put("success", true);
        when(tester.test("http://sonar.example.com", "squ_x")).thenReturn(ok);

        assertEquals(true, controller.testComponent(8L, true).get("success"));
    }

    @Test
    void optionsAllowPipelineConfigManagers() throws Exception {
        RequiresPermission permission = ComponentController.class.getMethod("options", String.class)
                .getAnnotation(RequiresPermission.class);
        assertTrue(Arrays.asList(permission.value()).containsAll(Arrays.asList(
                "credential:manage", "service:view", "service:manage", "pipeline_config:manage")),
                Arrays.toString(permission.value()));
    }
}
