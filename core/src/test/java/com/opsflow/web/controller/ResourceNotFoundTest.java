package com.opsflow.web.controller;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.opsflow.api.dto.BuildRequest;
import com.opsflow.api.dto.PipelineBoardViewDTO;
import com.opsflow.api.dto.PipelineStepDefDTO;
import com.opsflow.api.dto.PipelineTemplateDTO;
import com.opsflow.api.dto.CredentialDTO;
import com.opsflow.api.dto.RollbackRequest;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.exception.NotFoundException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.dao.mapper.ClusterMapper;
import com.opsflow.dao.mapper.CredentialMapper;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.mapper.PermissionMapper;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.mapper.PipelineStepDefMapper;
import com.opsflow.dao.mapper.PipelineTemplateMapper;
import com.opsflow.dao.mapper.PipelineViewMapper;
import com.opsflow.dao.mapper.ProjectMapper;
import com.opsflow.dao.mapper.RoleMapper;
import com.opsflow.dao.mapper.ServiceMapper;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.model.Env;
import com.opsflow.service.PipelineViewService;
import com.opsflow.service.ProjectAccessService;
import com.opsflow.service.impl.BuildServiceImpl;
import com.opsflow.service.impl.ClusterConnectivityServiceImpl;
import com.opsflow.service.impl.CredentialServiceImpl;
import com.opsflow.service.impl.NodeServiceImpl;
import com.opsflow.service.impl.PipelineRunServiceImpl;
import com.opsflow.service.impl.PipelineStepDefServiceImpl;
import com.opsflow.service.impl.PipelineTemplateServiceImpl;
import com.opsflow.service.impl.PipelineViewServiceImpl;
import com.opsflow.service.impl.pipeline.PipelineJobQueryService;
import com.opsflow.service.impl.pipeline.PipelineRebuildService;
import com.opsflow.service.impl.pipeline.PipelineRollbackService;
import com.opsflow.service.impl.pipeline.PipelineWebhookTriggerService;
import com.opsflow.web.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 按路径里的 ID 操作单条资源（查、改、删、子操作）时记录不存在：返回 404「资源不存在」，message 沿用原文案；
 * 请求体里引用的其他资源不存在仍返回 400。
 */
class ResourceNotFoundTest {

    private static MockMvc mvc(Object controller) {
        return MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    /** 注入一个查什么都返回 null 的 mapper */
    private static <T> T withNullMapper(T target, String field, Class<? extends BaseMapper<?>> type) {
        BaseMapper<?> mapper = mock(type);
        when(mapper.selectById(any())).thenReturn(null);
        ReflectionTestUtils.setField(target, field, mapper);
        return target;
    }

    private static <T> T withMock(T target, String field, Class<?> type) {
        ReflectionTestUtils.setField(target, field, mock(type));
        return target;
    }

    static Stream<Arguments> controllerEndpoints() {
        return Stream.of(
                Arguments.of("GET", "/api/user/99999999", "用户不存在",
                        (Supplier<Object>) () -> withNullMapper(new UserController(), "userMapper", UserMapper.class)),
                Arguments.of("PUT", "/api/user/99999999", "用户不存在",
                        (Supplier<Object>) () -> withNullMapper(new UserController(), "userMapper", UserMapper.class)),
                Arguments.of("DELETE", "/api/user/99999999", "用户不存在",
                        (Supplier<Object>) () -> withNullMapper(new UserController(), "userMapper", UserMapper.class)),
                Arguments.of("POST", "/api/user/99999999/two-factor/reset", "用户不存在",
                        (Supplier<Object>) () -> withNullMapper(new TwoFactorAdminController(), "userMapper", UserMapper.class)),
                Arguments.of("PUT", "/api/role/99999999", "角色不存在",
                        (Supplier<Object>) () -> withNullMapper(new RoleController(), "roleMapper", RoleMapper.class)),
                Arguments.of("DELETE", "/api/role/99999999", "角色不存在",
                        (Supplier<Object>) () -> withNullMapper(new RoleController(), "roleMapper", RoleMapper.class)),
                Arguments.of("PUT", "/api/permission/99999999", "权限不存在",
                        (Supplier<Object>) () -> withNullMapper(new PermissionController(), "permissionMapper", PermissionMapper.class)),
                Arguments.of("DELETE", "/api/permission/99999999", "权限不存在",
                        (Supplier<Object>) () -> withNullMapper(new PermissionController(), "permissionMapper", PermissionMapper.class)),
                Arguments.of("POST", "/api/node/99999999/reset-host-key", "节点不存在",
                        (Supplier<Object>) () -> withNullMapper(new NodeController(), "buildNodeMapper", BuildNodeMapper.class)),
                Arguments.of("DELETE", "/api/node/99999999", "节点不存在",
                        (Supplier<Object>) () -> withNullMapper(new NodeController(), "buildNodeMapper", BuildNodeMapper.class)),
                Arguments.of("POST", "/api/pipeline/99999999/clone", "流水线模版不存在",
                        (Supplier<Object>) () -> withNullMapper(new PipelineController(), "pipelineMapper", PipelineMapper.class)),
                Arguments.of("PUT", "/api/project/99999999", "项目不存在",
                        (Supplier<Object>) () -> withNullMapper(new ProjectController(), "projectMapper", ProjectMapper.class)),
                Arguments.of("DELETE", "/api/project/99999999", "项目不存在",
                        (Supplier<Object>) () -> withNullMapper(new ProjectController(), "projectMapper", ProjectMapper.class)),
                Arguments.of("GET", "/api/project/99999999/members", "项目不存在",
                        (Supplier<Object>) () -> withNullMapper(new ProjectController(), "projectMapper", ProjectMapper.class)),
                Arguments.of("POST", "/api/project/99999999/members", "项目不存在",
                        (Supplier<Object>) () -> withNullMapper(new ProjectController(), "projectMapper", ProjectMapper.class)),
                Arguments.of("DELETE", "/api/project/99999999/members/1", "项目不存在",
                        (Supplier<Object>) () -> withNullMapper(new ProjectController(), "projectMapper", ProjectMapper.class)));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("controllerEndpoints")
    void controllerResourceNotFoundIs404(String method, String path, String message, Supplier<Object> controller)
            throws Exception {
        mvc(controller.get()).perform(request(HttpMethod.valueOf(method), path)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error").value("资源不存在"))
                .andExpect(jsonPath("$.message").value(message));
    }

    static Stream<Arguments> serviceCalls() {
        return Stream.of(
                Arguments.of("POST /api/node/{id}/check-env", "节点不存在", (Executable) () ->
                        withNullMapper(new NodeServiceImpl(), "buildNodeMapper", BuildNodeMapper.class).checkEnvironment(9L)),
                Arguments.of("POST /api/cluster/{id}/test", "集群不存在", (Executable) () ->
                        withNullMapper(new ClusterConnectivityServiceImpl(), "clusterMapper", ClusterMapper.class).check(9L, null)),
                Arguments.of("PUT /api/pipeline-template/{id}", "模版不存在", (Executable) () ->
                        withNullMapper(new PipelineTemplateServiceImpl(), "pipelineTemplateMapper", PipelineTemplateMapper.class)
                                .update(9L, new PipelineTemplateDTO())),
                Arguments.of("PUT /api/pipeline-step-def/{id}", "步骤不存在", (Executable) () ->
                        withNullMapper(new PipelineStepDefServiceImpl(), "pipelineStepDefMapper", PipelineStepDefMapper.class)
                                .update(9L, new PipelineStepDefDTO())),
                Arguments.of("PUT /api/credential/{id}", "钥匙不存在", (Executable) () ->
                        withNullMapper(new CredentialServiceImpl(), "credentialMapper", CredentialMapper.class)
                                .update(9L, new CredentialDTO())),
                Arguments.of("PUT /api/pipeline-view/{id}", "视图不存在", (Executable) () ->
                        withNullMapper(new PipelineViewServiceImpl(), "pipelineViewMapper", PipelineViewMapper.class)
                                .update(9L, new PipelineBoardViewDTO())),
                Arguments.of("GET /api/build/{jobId}", "构建任务不存在", (Executable) () ->
                        withNullMapper(new BuildServiceImpl(), "buildJobMapper", BuildJobMapper.class).getBuildStatus(9L)),
                Arguments.of("GET /api/build/service/{serviceId}/branches", "服务不存在", (Executable) () ->
                        withMock(withNullMapper(new BuildServiceImpl(), "serviceMapper", ServiceMapper.class),
                                "projectAccessService", ProjectAccessService.class).getBranches(9L, "branch")),
                Arguments.of("PUT /api/pipeline-run/{jobId}", "流水线任务不存在", (Executable) () ->
                        withNullMapper(new PipelineRunServiceImpl(), "buildJobMapper", BuildJobMapper.class)
                                .updatePipelineJob(9L, new BuildRequest())),
                Arguments.of("DELETE /api/pipeline-run/{jobId}", "流水线任务不存在", (Executable) () ->
                        withNullMapper(new PipelineRunServiceImpl(), "buildJobMapper", BuildJobMapper.class).deletePipelineJob(9L)),
                Arguments.of("GET /api/pipeline-run/{jobId}/status 等（assertJobAccessible）", "流水线任务不存在", (Executable) () ->
                        withNullMapper(new PipelineRunServiceImpl(), "buildJobMapper", BuildJobMapper.class).assertJobAccessible(9L)),
                Arguments.of("GET /api/pipeline-run/{jobId}/stage-view", "流水线任务不存在", (Executable) () ->
                        withNullMapper(new PipelineJobQueryService(), "buildJobMapper", BuildJobMapper.class)
                                .getStageView(9L, 1, 10, null)),
                Arguments.of("GET /api/pipeline-run/{jobId}", "流水线任务不存在", (Executable) () ->
                        withNullMapper(new PipelineJobQueryService(), "buildJobMapper", BuildJobMapper.class).getPipelineJob(9L)),
                Arguments.of("GET /api/pipeline-run/{jobId}/rollback-candidates", "流水线任务不存在", (Executable) () ->
                        withNullMapper(new PipelineRollbackService(), "buildJobMapper", BuildJobMapper.class)
                                .listRollbackCandidates(9L)),
                Arguments.of("POST /api/pipeline-run/{jobId}/rollback", "流水线任务不存在", (Executable) () -> {
                    RollbackRequest request = new RollbackRequest();
                    request.setSourceJobId(8L);
                    withNullMapper(new PipelineRollbackService(), "buildJobMapper", BuildJobMapper.class)
                            .rollbackPipelineJob(9L, request);
                }),
                Arguments.of("POST /api/pipeline-run/{jobId}/build", "流水线任务不存在", (Executable) () ->
                        withNullMapper(new PipelineRebuildService(), "buildJobMapper", BuildJobMapper.class)
                                .rebuildPipelineJob(9L)),
                Arguments.of("PUT /api/pipeline-run/{jobId}/webhook", "流水线任务不存在", (Executable) () ->
                        withNullMapper(new PipelineWebhookTriggerService(), "buildJobMapper", BuildJobMapper.class)
                                .setWebhookEnabled(9L, true)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("serviceCalls")
    void serviceResourceNotFoundThrowsNotFound(String endpoint, String message, Executable call) {
        NotFoundException e = assertThrows(NotFoundException.class, call);
        assertEquals(message, e.getMessage());
    }

    /** 对照：请求体里引用的环境所属集群不存在，仍是 400 */
    @Test
    void referencedClusterMissingStays400() throws Exception {
        EnvController controller = new EnvController();
        EnvMapper envMapper = mock(EnvMapper.class);
        Env env = new Env();
        env.setId(5L);
        env.setName("测试");
        when(envMapper.selectById(any())).thenReturn(env);
        ReflectionTestUtils.setField(controller, "envMapper", envMapper);
        withNullMapper(controller, "clusterMapper", ClusterMapper.class);

        mvc(controller).perform(request(HttpMethod.PUT, "/api/env/5")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"测试\",\"clusterId\":99999999}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("关联的集群不存在"));
    }

    /** 对照：发起构建时请求体里的服务不存在，仍是业务错误（400），不是 404 */
    @Test
    void startBuildWithMissingServiceStays400() {
        BuildServiceImpl service = withMock(withMock(withNullMapper(new BuildServiceImpl(), "serviceMapper", ServiceMapper.class),
                "projectAccessService", ProjectAccessService.class), "pipelineViewService", PipelineViewService.class);
        BuildRequest request = new BuildRequest();
        request.setServiceId(9L);
        request.setEnvId(1L);
        request.setPipelineTemplateId(1L);
        BusinessException e = assertThrows(BusinessException.class, () -> service.startBuild(request));
        assertFalse(e instanceof NotFoundException, "请求体引用的服务不存在应保持 400");
    }
}
