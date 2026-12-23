package com.opsflow.service.impl.pipeline;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 任务所在环境被删除后，重建要直接拒绝：以前环境查成 null 会绕过生产部署策略，先建出一条注定失败的任务。
 */
class PipelineRebuildEnvDeletedTest {

    @Test
    void rebuildIsRejectedWhenTheEnvWasDeleted() {
        PipelineRebuildService rebuild = MockInjector.inject(new PipelineRebuildService());
        BuildJobMapper buildJobMapper = MockInjector.field(rebuild, "buildJobMapper");
        PipelineJobSupport support = MockInjector.field(rebuild, "support");
        PipelineMapper pipelineMapper = MockInjector.field(rebuild, "pipelineMapper");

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
        Pipeline pipeline = new Pipeline();
        pipeline.setId(5L);
        pipeline.setPipelineType("cicd");
        when(pipelineMapper.selectById(5L)).thenReturn(pipeline);
        // envMapper 是 mock，环境 10 查不到，相当于已被删除

        BusinessException e = assertThrows(BusinessException.class, () -> rebuild.rebuildPipelineJob(30L));

        assertTrue(e.getMessage().contains("ID 10"), e.getMessage());
        assertTrue(e.getMessage().contains("已被删除"), e.getMessage());
        verify(buildJobMapper, never()).insert(any(BuildJob.class));
    }
}
