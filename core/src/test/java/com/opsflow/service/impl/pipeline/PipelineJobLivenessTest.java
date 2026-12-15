package com.opsflow.service.impl.pipeline;

import com.opsflow.common.constant.BuildStatus;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.BuildJobStageMapper;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.mapper.ServiceMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.BuildJobStage;
import com.opsflow.dao.model.Env;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.integration.pipeline.PipelineJobDispatcher;
import com.opsflow.service.PipelineNotifyService;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 排队任务出队、执行线程还没 markActive 的瞬间，查询触发的存活判定不能把它当成「创建但未执行」标记失败；
 * 执行线程拿到已是终态的 Job 时不能再改回 BUILDING 继续跑。
 * <p>单元测试不跑真线程：用 mock 把调度器固定在「已出队（isQueued=false）、仍在执行（isActive=true）、未 markActive」的状态。</p>
 */
class PipelineJobLivenessTest {

    private static BuildJob buildingJobQueuedLongAgo() {
        BuildJob job = new BuildJob();
        job.setId(7L);
        job.setJobNumber("BUILD-007");
        job.setStatus(BuildStatus.BUILDING);
        // startTime 还是排队前写的时间，超过 30 秒的「创建未执行」阈值
        job.setStartTime(LocalDateTime.now().minusSeconds(60));
        return job;
    }

    private static BuildJobStage pending() {
        BuildJobStage stage = new BuildJobStage();
        stage.setStatus("PENDING");
        return stage;
    }

    private PipelineJobLiveness liveness(boolean queued, boolean active) {
        PipelineJobLiveness liveness = MockInjector.inject(new PipelineJobLiveness());
        PipelineJobDispatcher dispatcher = MockInjector.field(liveness, "pipelineJobDispatcher");
        when(dispatcher.isQueued(7L)).thenReturn(queued);
        when(dispatcher.isActive(7L)).thenReturn(active);
        BuildJobStageMapper stageMapper = MockInjector.field(liveness, "buildJobStageMapper");
        when(stageMapper.selectList(any())).thenReturn(Arrays.asList(pending(), pending()));
        return liveness;
    }

    @Test
    void 出队到执行线程接管之间不判失败() {
        PipelineJobLiveness liveness = liveness(false, true);
        BuildJob job = buildingJobQueuedLongAgo();

        liveness.refreshStaleRunningJob(job);

        assertEquals(BuildStatus.BUILDING, job.getStatus());
        BuildJobMapper jobMapper = MockInjector.field(liveness, "buildJobMapper");
        verify(jobMapper, never()).updateById(any(BuildJob.class));
        PipelineNotifyService notify = MockInjector.field(liveness, "pipelineNotifyService");
        verify(notify, never()).notifyJobFinished(any());
        BuildJobLifecycleNotifier lifecycle = MockInjector.field(liveness, "lifecycleNotifier");
        verify(lifecycle, never()).jobFinished(any(), any());
    }

    @Test
    void 调度器里已没有的任务仍按创建未执行回收() {
        PipelineJobLiveness liveness = liveness(false, false);
        BuildJob job = buildingJobQueuedLongAgo();

        liveness.refreshStaleRunningJob(job);

        assertEquals(BuildStatus.FAILED, job.getStatus());
    }

    @Test
    void 执行线程拿到已失败的任务直接退出_不改回执行中() {
        PipelineJobRunner runner = MockInjector.inject(new PipelineJobRunner());
        BuildJobMapper jobMapper = MockInjector.field(runner, "buildJobMapper");
        BuildJob failed = buildingJobQueuedLongAgo();
        failed.setStatus(BuildStatus.FAILED);
        failed.setServiceId(1L);
        failed.setEnvId(2L);
        failed.setPipelineTemplateId(3L);
        when(jobMapper.selectById(7L)).thenReturn(failed);
        ServiceMapper serviceMapper = MockInjector.field(runner, "serviceMapper");
        when(serviceMapper.selectById(anyLong())).thenReturn(new com.opsflow.dao.model.Service());
        EnvMapper envMapper = MockInjector.field(runner, "envMapper");
        when(envMapper.selectById(anyLong())).thenReturn(new Env());
        PipelineMapper pipelineMapper = MockInjector.field(runner, "pipelineMapper");
        when(pipelineMapper.selectById(anyLong())).thenReturn(new Pipeline());

        runner.executeBuildJobAsync(7L);

        // 不写回 BUILDING，也不再写一次终态
        verify(jobMapper, never()).updateById(any(BuildJob.class));
        PipelineNotifyService notify = MockInjector.field(runner, "pipelineNotifyService");
        verify(notify, never()).notifyJobFinished(any());
        BuildJobLifecycleNotifier lifecycle = MockInjector.field(runner, "lifecycleNotifier");
        verify(lifecycle, never()).jobFinished(any(), any());
    }
}
