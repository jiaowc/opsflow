package com.opsflow.service.impl.pipeline;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.Env;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 点「运行」时先做节点预检查，没选节点直接提示、不生成构建记录；
 * Git 推送触发不做预检查，照常生成记录，在构建记录里看到失败原因。
 */
class PipelineNodePreflightCallSiteTest {

    private PipelineRebuildService rebuild;
    private BuildJobMapper buildJobMapper;
    private PipelineNodePreflight preflight;
    private Pipeline pipeline;

    @BeforeEach
    void setUp() {
        rebuild = MockInjector.inject(new PipelineRebuildService());
        buildJobMapper = MockInjector.field(rebuild, "buildJobMapper");
        preflight = MockInjector.field(rebuild, "pipelineNodePreflight");
        PipelineJobSupport support = MockInjector.field(rebuild, "support");
        PipelineMapper pipelineMapper = MockInjector.field(rebuild, "pipelineMapper");
        EnvMapper envMapper = MockInjector.field(rebuild, "envMapper");

        BuildJob latest = new BuildJob();
        latest.setId(30L);
        latest.setTaskName("order-dev");
        latest.setServiceId(1L);
        latest.setEnvId(10L);
        latest.setBranch("main");
        latest.setPipelineTemplateId(5L);
        when(buildJobMapper.selectById(30L)).thenReturn(latest);
        when(support.resolveAnchorJob(any(BuildJob.class))).thenReturn(latest);
        when(support.resolveLatestJobInGroup(any(BuildJob.class))).thenReturn(latest);
        Env env = new Env();
        env.setId(10L);
        env.setName("dev");
        when(envMapper.selectById(10L)).thenReturn(env);
        pipeline = new Pipeline();
        pipeline.setId(5L);
        pipeline.setName("backend-pipeline");
        pipeline.setPipelineType("cicd");
        pipeline.setStatus(1);
        when(pipelineMapper.selectById(5L)).thenReturn(pipeline);
        doThrow(new BusinessException("流水线模版「backend-pipeline」没有选择构建节点"))
                .when(preflight).assertNodesSelected(eq(pipeline), any(Env.class), any());
    }

    @Test
    void runIsRejectedBeforeCreatingABuildRecord() {
        assertThrows(BusinessException.class, () -> rebuild.rebuildPipelineJob(30L));

        verify(buildJobMapper, never()).insert(any(BuildJob.class));
    }

    @Test
    void webhookStillCreatesTheBuildRecord() {
        assertDoesNotThrow(() -> rebuild.rebuildForWebhook(30L, "webhook"));

        verify(preflight, never()).assertNodesSelected(any(), any(), any());
        verify(buildJobMapper).insert(any(BuildJob.class));
    }
}
