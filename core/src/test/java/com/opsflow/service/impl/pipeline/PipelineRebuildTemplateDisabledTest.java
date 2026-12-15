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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 流水线模版禁用后，已有任务点 Run、Git 推送都不能再构建（与新建、编辑、回滚一致）。
 */
class PipelineRebuildTemplateDisabledTest {

    private PipelineRebuildService rebuild;
    private BuildJobMapper buildJobMapper;
    private Pipeline pipeline;

    @BeforeEach
    void setUp() {
        rebuild = MockInjector.inject(new PipelineRebuildService());
        buildJobMapper = MockInjector.field(rebuild, "buildJobMapper");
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
        pipeline.setPipelineType("cicd");
        when(pipelineMapper.selectById(5L)).thenReturn(pipeline);
    }

    @Test
    void runIsRejectedWhenTheTemplateIsDisabled() {
        pipeline.setStatus(0);

        BusinessException e = assertThrows(BusinessException.class, () -> rebuild.rebuildPipelineJob(30L));

        assertTrue(e.getMessage().contains("已禁用"), e.getMessage());
        verify(buildJobMapper, never()).insert(any(BuildJob.class));
    }

    @Test
    void webhookBuildIsRejectedWhenTheTemplateIsDisabled() {
        pipeline.setStatus(0);

        BusinessException e = assertThrows(BusinessException.class, () -> rebuild.rebuildForWebhook(30L, "webhook"));

        assertTrue(e.getMessage().contains("已禁用"), e.getMessage());
        verify(buildJobMapper, never()).insert(any(BuildJob.class));
    }

    @Test
    void enabledTemplateStillRebuilds() {
        pipeline.setStatus(1);

        assertDoesNotThrow(() -> rebuild.rebuildPipelineJob(30L));

        verify(buildJobMapper).insert(any(BuildJob.class));
    }
}
