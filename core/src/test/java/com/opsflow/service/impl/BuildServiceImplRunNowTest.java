package com.opsflow.service.impl;

import com.opsflow.api.dto.BuildRequest;
import com.opsflow.api.dto.BuildResponse;
import com.opsflow.common.constant.BuildStatus;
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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 新建流水线任务（POST /api/build/start）的「保存后立即运行」：
 * runNow=false 只保存，状态 CREATED，不进准备阶段、不执行，也不因同服务同环境有任务在跑、模版没选节点而拦下
 * （点「运行」时再查）；
 * 不传 runNow（旧客户端、脚本）与以前一样立即构建。
 */
class BuildServiceImplRunNowTest {

    private BuildServiceImpl service;
    private BuildJobMapper buildJobMapper;
    private PipelineRunService pipelineRunService;
    private PipelineNodePreflight preflight;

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
        preflight = mock(PipelineNodePreflight.class);
        ReflectionTestUtils.setField(service, "pipelineNodePreflight", preflight);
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
    void runNowFalseOnlySavesAsCreated() {
        BuildRequest req = request(null);
        req.setRunNow(false);

        BuildResponse response = service.startBuild(req);

        ArgumentCaptor<BuildJob> saved = ArgumentCaptor.forClass(BuildJob.class);
        verify(buildJobMapper).insert(saved.capture());
        assertEquals(BuildStatus.CREATED, saved.getValue().getStatus());
        assertNull(saved.getValue().getStartTime());
        assertEquals(BuildStatus.CREATED, response.getStatus());
        verify(pipelineRunService, never()).prepareAndExecuteAsync(any());
        verify(pipelineRunService, never()).assertNoRunningBuild(any(), any());
        verify(preflight, never()).assertNodesSelected(any(), any(), any());
    }

    @Test
    void runNowMissingKeepsOldBehaviour() {
        service.startBuild(request(null));

        ArgumentCaptor<BuildJob> saved = ArgumentCaptor.forClass(BuildJob.class);
        verify(buildJobMapper).insert(saved.capture());
        assertEquals(BuildStatus.PENDING, saved.getValue().getStatus());
        verify(pipelineRunService).assertNoRunningBuild(1L, 10L);
        verify(preflight).assertNodesSelected(any(), any(), any());
        verify(pipelineRunService).prepareAndExecuteAsync(any());
    }

    @Test
    void runNowTrueBuildsImmediately() {
        BuildRequest req = request(null);
        req.setRunNow(true);

        service.startBuild(req);

        verify(pipelineRunService).prepareAndExecuteAsync(any());
    }

    /** 副本数：填了就存到任务上；不填为空（跟随环境，不把环境的值拷进来）；超出 0 ~ 100 拒绝 */
    @Test
    void replicasIsSavedOnTheTask() {
        BuildRequest req = request(null);
        req.setReplicas(2);
        service.startBuild(req);
        ArgumentCaptor<BuildJob> saved = ArgumentCaptor.forClass(BuildJob.class);
        verify(buildJobMapper).insert(saved.capture());
        assertEquals(Integer.valueOf(2), saved.getValue().getReplicas());
        assertNull(saved.getValue().getAppliedReplicas(), "实际用的值执行时才确定");
    }

    @Test
    void replicasLeftEmptyFollowsEnv() {
        service.startBuild(request(null));
        ArgumentCaptor<BuildJob> saved = ArgumentCaptor.forClass(BuildJob.class);
        verify(buildJobMapper).insert(saved.capture());
        assertNull(saved.getValue().getReplicas());
    }

    @Test
    void replicasOutOfRangeIsRejected() {
        BuildRequest req = request(null);
        req.setReplicas(101);
        org.junit.jupiter.api.Assertions.assertThrows(com.opsflow.common.exception.BusinessException.class,
                () -> service.startBuild(req));
        verify(buildJobMapper, never()).insert(any(BuildJob.class));
    }
}
