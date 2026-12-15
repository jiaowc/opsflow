package com.opsflow.service.impl;

import com.opsflow.api.dto.BuildRequest;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.mapper.ServiceMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.dao.model.Service;
import com.opsflow.service.PipelineRunService;
import com.opsflow.service.PipelineViewService;
import com.opsflow.service.ProjectAccessService;
import com.opsflow.service.impl.pipeline.PipelineNodePreflight;
import com.opsflow.spi.ProdDeployTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import static com.opsflow.spi.ProdDeployTestSupport.env;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 发起构建（POST /api/build/start）：构建参数写成 JSON 失败时不能丢掉参数继续构建，
 * 要报服务端错误（500），不落库、不启动。
 */
class BuildServiceImplParamsTest {

    private BuildServiceImpl service;
    private BuildJobMapper buildJobMapper;
    private PipelineRunService pipelineRunService;

    @BeforeEach
    void setUp() {
        service = new BuildServiceImpl();
        buildJobMapper = mock(BuildJobMapper.class);
        pipelineRunService = mock(PipelineRunService.class);
        ServiceMapper serviceMapper = mock(ServiceMapper.class);
        EnvMapper envMapper = mock(EnvMapper.class);
        PipelineMapper pipelineMapper = mock(PipelineMapper.class);

        Service svc = new Service();
        svc.setId(1L);
        svc.setName("order");
        when(serviceMapper.selectById(1L)).thenReturn(svc);
        when(envMapper.selectById(10L)).thenReturn(env(10L, "test", "nonprod"));
        Pipeline pipeline = new Pipeline();
        pipeline.setId(3L);
        pipeline.setStatus(1);
        when(pipelineMapper.selectById(3L)).thenReturn(pipeline);

        ReflectionTestUtils.setField(service, "buildJobMapper", buildJobMapper);
        ReflectionTestUtils.setField(service, "serviceMapper", serviceMapper);
        ReflectionTestUtils.setField(service, "envMapper", envMapper);
        ReflectionTestUtils.setField(service, "pipelineMapper", pipelineMapper);
        ReflectionTestUtils.setField(service, "pipelineRunService", pipelineRunService);
        ReflectionTestUtils.setField(service, "pipelineViewService", mock(PipelineViewService.class));
        ReflectionTestUtils.setField(service, "projectAccessService", mock(ProjectAccessService.class));
        ReflectionTestUtils.setField(service, "prodDeployPolicy", ProdDeployTestSupport.communityPolicy());
        ReflectionTestUtils.setField(service, "pipelineNodePreflight", mock(PipelineNodePreflight.class));
    }

    @AfterEach
    void tearDown() {
        ProdDeployTestSupport.logout();
    }

    private static BuildRequest request(BuildRequest.BuildParameters params) {
        BuildRequest request = new BuildRequest();
        request.setServiceId(1L);
        request.setEnvId(10L);
        request.setBranch("main");
        request.setPipelineTemplateId(3L);
        request.setBuildParameters(params);
        return request;
    }

    @Test
    void paramsSerializeFailureIsServerErrorAndNothingStarts() {
        BuildRequest.BuildParameters broken = new BuildRequest.BuildParameters() {
            @Override
            public String getENV() {
                throw new IllegalStateException("取值失败");
            }
        };

        assertThrows(IllegalStateException.class, () -> service.startBuild(request(broken)));

        verify(buildJobMapper, never()).insert(any(BuildJob.class));
        verify(pipelineRunService, never()).prepareAndExecuteAsync(any());
    }

    @Test
    void normalParamsAreSaved() {
        BuildRequest.BuildParameters params = new BuildRequest.BuildParameters();
        params.setENV("uat");
        params.setReplicas(2);

        service.startBuild(request(params));

        ArgumentCaptor<BuildJob> saved = ArgumentCaptor.forClass(BuildJob.class);
        verify(buildJobMapper).insert(saved.capture());
        String json = saved.getValue().getBuildParameters();
        assertTrue(json.contains("\"env\":\"uat\"") && json.contains("\"replicas\":2"), json);
        verify(pipelineRunService).prepareAndExecuteAsync(any());
    }
}
