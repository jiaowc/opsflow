package com.opsflow.web.controller;

import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.dao.mapper.ClusterMapper;
import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.mapper.PermissionMapper;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.mapper.RoleMapper;
import com.opsflow.dao.mapper.RolePermissionMapper;
import com.opsflow.dao.mapper.ServiceMapper;
import com.opsflow.dao.model.Role;
import com.opsflow.service.CredentialService;
import com.opsflow.service.PipelineStepDefService;
import com.opsflow.service.PipelineTemplateService;
import com.opsflow.service.PipelineViewService;
import com.opsflow.web.exception.GlobalExceptionHandler;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 按 ID 查详情：记录不存在时返回 404 和 {"error":"资源不存在","message":"xx不存在"}，
 * 不再返回 200 空正文（前端 response.json() 会因空正文抛异常）。
 */
class GetDetailNotFoundTest {

    private static MockMvc mvc(Object controller) {
        return MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void roleNotFoundIs404Json() throws Exception {
        RoleController controller = new RoleController();
        RoleMapper roleMapper = mock(RoleMapper.class);
        when(roleMapper.selectById(any())).thenReturn(null);
        ReflectionTestUtils.setField(controller, "roleMapper", roleMapper);

        mvc(controller).perform(get("/api/role/99999999"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error").value("资源不存在"))
                .andExpect(jsonPath("$.message").value("角色不存在"));
    }

    @Test
    void roleFoundStays200() throws Exception {
        RoleController controller = new RoleController();
        RoleMapper roleMapper = mock(RoleMapper.class);
        Role role = new Role();
        role.setId(7L);
        role.setName("运维");
        when(roleMapper.selectById(any())).thenReturn(role);
        ReflectionTestUtils.setField(controller, "roleMapper", roleMapper);
        ReflectionTestUtils.setField(controller, "rolePermissionMapper", mock(RolePermissionMapper.class));

        mvc(controller).perform(get("/api/role/7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(7))
                .andExpect(jsonPath("$.name").value("运维"));
    }

    /** 注入一个查什么都返回 null 的 mapper（BaseMapper.selectById） */
    private static <M extends BaseMapper<?>> Object withNullMapper(Object controller, String field, Class<M> type) {
        M mapper = mock(type);
        when(mapper.selectById(any())).thenReturn(null);
        ReflectionTestUtils.setField(controller, field, mapper);
        return controller;
    }

    /** 注入一个 mock 的 service（未打桩的 getById 默认返回 null） */
    private static Object withMock(Object controller, String field, Class<?> type) {
        ReflectionTestUtils.setField(controller, field, mock(type));
        return controller;
    }

    static Stream<Arguments> sameKindEndpoints() {
        return Stream.of(
                Arguments.of("/api/cluster/99999999", "集群不存在",
                        (Supplier<Object>) () -> withNullMapper(new ClusterController(), "clusterMapper", ClusterMapper.class)),
                Arguments.of("/api/component/99999999", "组件不存在",
                        (Supplier<Object>) () -> withNullMapper(new ComponentController(), "componentMapper", ComponentMapper.class)),
                Arguments.of("/api/credential/99999999", "钥匙不存在",
                        (Supplier<Object>) () -> withMock(new CredentialController(), "credentialService", CredentialService.class)),
                Arguments.of("/api/env/99999999", "环境不存在",
                        (Supplier<Object>) () -> withNullMapper(new EnvController(), "envMapper", EnvMapper.class)),
                Arguments.of("/api/node/99999999", "节点不存在",
                        (Supplier<Object>) () -> withNullMapper(new NodeController(), "buildNodeMapper", BuildNodeMapper.class)),
                Arguments.of("/api/permission/99999999", "权限不存在",
                        (Supplier<Object>) () -> withNullMapper(new PermissionController(), "permissionMapper", PermissionMapper.class)),
                Arguments.of("/api/pipeline/99999999", "流水线模版不存在",
                        (Supplier<Object>) () -> withNullMapper(new PipelineController(), "pipelineMapper", PipelineMapper.class)),
                Arguments.of("/api/pipeline-step-def/99999999", "步骤不存在",
                        (Supplier<Object>) () -> withMock(new PipelineStepDefController(), "pipelineStepDefService", PipelineStepDefService.class)),
                Arguments.of("/api/pipeline-template/99999999", "模版不存在",
                        (Supplier<Object>) () -> withMock(new PipelineTemplateController(), "pipelineTemplateService", PipelineTemplateService.class)),
                Arguments.of("/api/pipeline-view/99999999", "视图不存在",
                        (Supplier<Object>) () -> withMock(new PipelineViewController(), "pipelineViewService", PipelineViewService.class)),
                Arguments.of("/api/service/99999999", "服务不存在",
                        (Supplier<Object>) () -> withNullMapper(new ServiceController(), "serviceMapper", ServiceMapper.class)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("sameKindEndpoints")
    void sameKindDetailNotFoundIs404Json(String path, String message, Supplier<Object> controller) throws Exception {
        mvc(controller.get()).perform(get(path))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error").value("资源不存在"))
                .andExpect(jsonPath("$.message").value(message));
    }

    /** 修改接口：记录不存在时同样返回 404，不再返回 200 空正文 */
    static Stream<Arguments> updateEndpoints() {
        return Stream.of(
                Arguments.of("/api/cluster/99999999", "集群不存在",
                        (Supplier<Object>) () -> withNullMapper(new ClusterController(), "clusterMapper", ClusterMapper.class)),
                Arguments.of("/api/component/99999999", "组件不存在",
                        (Supplier<Object>) () -> withNullMapper(new ComponentController(), "componentMapper", ComponentMapper.class)),
                Arguments.of("/api/env/99999999", "环境不存在",
                        (Supplier<Object>) () -> withNullMapper(new EnvController(), "envMapper", EnvMapper.class)),
                Arguments.of("/api/node/99999999", "节点不存在",
                        (Supplier<Object>) () -> withNullMapper(new NodeController(), "buildNodeMapper", BuildNodeMapper.class)),
                Arguments.of("/api/pipeline/99999999", "流水线模版不存在",
                        (Supplier<Object>) () -> withNullMapper(new PipelineController(), "pipelineMapper", PipelineMapper.class)),
                Arguments.of("/api/service/99999999", "服务不存在",
                        (Supplier<Object>) () -> withNullMapper(new ServiceController(), "serviceMapper", ServiceMapper.class)));
    }

    @ParameterizedTest(name = "PUT {0}")
    @MethodSource("updateEndpoints")
    void updateNotFoundIs404Json(String path, String message, Supplier<Object> controller) throws Exception {
        mvc(controller.get()).perform(put(path).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error").value("资源不存在"))
                .andExpect(jsonPath("$.message").value(message));
    }
}
