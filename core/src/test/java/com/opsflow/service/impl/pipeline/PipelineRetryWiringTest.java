package com.opsflow.service.impl.pipeline;

import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.BuildJobStage;
import com.opsflow.dao.model.BuildNode;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.support.MockInjector;
import com.opsflow.web.audit.AuditActionResolver;
import com.opsflow.web.controller.PipelineRunController;
import com.opsflow.web.security.RequiresPermission;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 重跑涉及的几处接线：耗时口径、固定构建节点、排队后不刷新开始时间、接口权限、操作审计。
 */
class PipelineRetryWiringTest {

    private static BuildJobStage stageWithDuration(Long ms) {
        BuildJobStage s = new BuildJobStage();
        s.setDurationMs(ms);
        return s;
    }

    @Test
    void retriedRecordDurationIsTheSumOfStageDurations() {
        BuildJob job = new BuildJob();
        job.setStartTime(LocalDateTime.of(2026, 12, 9, 10, 0, 0));
        job.setEndTime(LocalDateTime.of(2026, 12, 9, 12, 0, 0));
        job.setRetryCount(1);

        Long ms = PipelineJobQueryService.jobDurationMillis(job,
                Arrays.asList(stageWithDuration(1000L), stageWithDuration(null), stageWithDuration(2500L)));

        assertEquals(Long.valueOf(3500L), ms, "两次运行之间的空档不算进耗时");
    }

    @Test
    void normalRecordDurationIsStillStartToEnd() {
        BuildJob job = new BuildJob();
        job.setStartTime(LocalDateTime.of(2026, 12, 9, 10, 0, 0));
        job.setEndTime(LocalDateTime.of(2026, 12, 9, 10, 0, 7));
        job.setRetryCount(0);

        assertEquals(Long.valueOf(7000L), PipelineJobQueryService.jobDurationMillis(job,
                Arrays.asList(stageWithDuration(1000L))));
    }

    @Test
    void retriedRecordReusesTheOriginalBuildNode() {
        PipelineJobRunner runner = MockInjector.inject(new PipelineJobRunner());
        BuildNodeSelector selector = MockInjector.field(runner, "nodeSelector");
        BuildNodeMapper nodeMapper = MockInjector.field(runner, "buildNodeMapper");
        Pipeline pipeline = new Pipeline();
        pipeline.setBuildNodeIds("3,4");
        when(selector.selectBuildNodeId(pipeline)).thenReturn(4L);
        BuildNode node = new BuildNode();
        node.setId(3L);
        when(nodeMapper.selectById(3L)).thenReturn(node);

        BuildJob retried = new BuildJob();
        retried.setRetryCount(1);
        retried.setBuildNodeId(3L);
        assertEquals(Long.valueOf(3L), ReflectionTestUtils.invokeMethod(runner, "chooseBuildNodeId", retried, pipeline));

        BuildJob fresh = new BuildJob();
        fresh.setRetryCount(0);
        assertEquals(Long.valueOf(4L), ReflectionTestUtils.invokeMethod(runner, "chooseBuildNodeId", fresh, pipeline));
        assertEquals(Long.valueOf(4L), fresh.getBuildNodeId(), "记下这次用的节点，供以后重跑");
    }

    @Test
    void retriedRecordKeepsItsFirstStartTimeAfterQueueing() {
        PipelineJobRunner runner = MockInjector.inject(new PipelineJobRunner());
        BuildJobMapper mapper = MockInjector.field(runner, "buildJobMapper");
        BuildJob job = new BuildJob();
        job.setId(30L);
        job.setRetryCount(1);
        when(mapper.selectById(30L)).thenReturn(job);

        ReflectionTestUtils.invokeMethod(runner, "markActualStart", 30L, 5000L);

        verify(mapper, never()).updateById(any(BuildJob.class));
    }

    @Test
    void retriedRecordIsNotTakenAsStuckBecauseOfItsOldStartTime() {
        PipelineJobLiveness liveness = MockInjector.inject(new PipelineJobLiveness());
        BuildJob job = new BuildJob();
        job.setRetryCount(1);
        job.setStartTime(LocalDateTime.now().minusDays(1));
        job.setUpdateTime(LocalDateTime.now());
        BuildJobStage pending = new BuildJobStage();
        pending.setStatus("PENDING");

        assertEquals(false, liveness.isStuckPreparedJob(job, Arrays.asList(pending)),
                "重跑刚提交、还没开始执行时不能按第一次的开始时间判为僵死");

        job.setRetryCount(0);
        job.setUpdateTime(null);
        assertEquals(true, liveness.isStuckPreparedJob(job, Arrays.asList(pending)));
    }

    @Test
    void retryEndpointsRequireRunPermission() throws Exception {
        Method retry = PipelineRunController.class.getMethod("retryFromStep", Long.class,
                com.opsflow.api.dto.PipelineRetryRequest.class);
        assertNotNull(retry.getAnnotation(PostMapping.class));
        assertArrayEquals(new String[]{"/{jobId}/retry"}, retry.getAnnotation(PostMapping.class).value());
        assertArrayEquals(new String[]{"pipeline:run"}, retry.getAnnotation(RequiresPermission.class).value());

        Method options = PipelineRunController.class.getMethod("getRetryOptions", Long.class);
        assertArrayEquals(new String[]{"/{jobId}/retry-options"}, options.getAnnotation(GetMapping.class).value());
    }

    @Test
    void retryIsAuditedWithItsOwnLabel() {
        assertEquals("从指定步骤重新运行", AuditActionResolver.actionName("POST", "/api/pipeline-run/30/retry"));
    }
}
