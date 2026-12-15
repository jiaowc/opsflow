package com.opsflow.web.controller;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.model.Component;
import com.opsflow.integration.registry.ImageRegistryService;
import com.opsflow.integration.registry.RegistryException;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** /api/registry：能力查询、设默认、错误转成业务异常；/api/harbor 旧接口照常可用 */
class RegistryControllerTest {

    private RegistryController controller;
    private ImageRegistryService service;

    @BeforeEach
    void setUp() {
        controller = MockInjector.inject(new RegistryController());
        service = MockInjector.field(controller, "imageRegistryService");
    }

    @Test
    void capabilitiesDescribeTheDefaultRegistry() {
        Component component = new Component();
        component.setId(4L);
        component.setName("lab-registry");
        when(service.resolveDefaultComponent()).thenReturn(component);
        when(service.defaultType()).thenReturn("registry_v2");
        when(service.getRegistryHost(null)).thenReturn("10.0.0.5:5000");
        when(service.supportsBrowse()).thenReturn(false);

        Map<String, Object> caps = controller.capabilities();
        assertEquals(true, caps.get("configured"));
        assertEquals("registry_v2", caps.get("type"));
        assertEquals(4L, caps.get("componentId"));
        assertEquals("10.0.0.5:5000", caps.get("registry"));
        assertEquals(false, caps.get("supportsBrowse"));
    }

    @Test
    void setDefaultParsesIdAndClears() {
        controller.setDefault(Collections.singletonMap("componentId", "7"));
        verify(service).setDefaultComponent(7L);
        controller.setDefault(Collections.singletonMap("componentId", ""));
        verify(service).setDefaultComponent(null);

        assertEquals("组件 ID 无效", assertThrows(BusinessException.class,
                () -> controller.setDefault(Collections.singletonMap("componentId", "x"))).getMessage());
        doThrow(new RegistryException("只能把启用的镜像仓库组件设为默认")).when(service).setDefaultComponent(9L);
        assertEquals("只能把启用的镜像仓库组件设为默认", assertThrows(BusinessException.class,
                () -> controller.setDefault(Collections.singletonMap("componentId", 9))).getMessage());
    }

    @Test
    void missingRegistryAndFailuresBecomeBusinessErrors() {
        assertThrows(BusinessException.class, controller::getRegistry);
        when(service.listNamespaces()).thenThrow(new RegistryException("未找到启用的镜像仓库组件，请在「凭据与集成 → 组件」中配置"));
        assertEquals("获取命名空间失败: 未找到启用的镜像仓库组件，请在「凭据与集成 → 组件」中配置",
                assertThrows(BusinessException.class, controller::namespaces).getMessage());
    }

    @Test
    void legacyHarborEndpointsDelegateToTheSameService() {
        HarborController legacy = MockInjector.inject(new HarborController());
        ImageRegistryService legacyService = MockInjector.field(legacy, "imageRegistryService");
        when(legacyService.getRegistryHost(null)).thenReturn("harbor.local");
        when(legacyService.listServiceVersions("order", "prod")).thenReturn(Collections.singletonList("v1"));
        assertEquals("harbor.local", legacy.getRegistry().get("registry"));
        assertEquals(Collections.singletonList("v1"), legacy.getServiceVersions("order", "prod"));
    }

    // ---- 列表不完整时加响应头，前端据此提示 ----

    private MockHttpServletResponse bindResponse() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest(), response));
        return response;
    }

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    /** 修复后新增的「不完整列表」；修复前没有这个类，返回 null，用例按失败处理 */
    @SuppressWarnings("unchecked")
    private static List<String> truncatedList(String reason, String... items) {
        try {
            Class<?> type = Class.forName("com.opsflow.integration.registry.PartialList");
            return (List<String>) type.getMethod("truncated", java.util.Collection.class, String.class)
                    .invoke(null, Arrays.asList(items), reason);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    @Test
    void 标签列表不完整时带响应头_响应体仍是数组() {
        MockHttpServletResponse response = bindResponse();
        List<String> partial = truncatedList("pages", "20261204000000");
        org.junit.jupiter.api.Assertions.assertNotNull(partial, "缺少表示列表不完整的 PartialList");
        when(service.listTags("prod", "app")).thenReturn(partial);
        assertEquals(Arrays.asList("20261204000000"), controller.tags("prod", "app"));
        assertEquals("pages", response.getHeader("X-OpsFlow-List-Truncated"));
    }

    @Test
    void 对照_列表完整时不带响应头() {
        MockHttpServletResponse response = bindResponse();
        when(service.listTags("prod", "app")).thenReturn(Arrays.asList("v1"));
        assertEquals(Arrays.asList("v1"), controller.tags("prod", "app"));
        assertNull(response.getHeader("X-OpsFlow-List-Truncated"));
    }
}
