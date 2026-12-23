package com.opsflow.service.impl.pipeline;

import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.Env;
import com.opsflow.dao.model.Service;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 执行参数里的 ${replicas}：流水线任务 → 环境默认 → 1；第一次执行时记进 applied_replicas，
 * 在原记录上重新运行沿用记录里的值。
 */
class PipelineJobRunnerReplicasTest {

    private PipelineJobRunner runner;
    private PipelineJobSupport support;
    private BuildJobMapper buildJobMapper;
    private Env env;

    @BeforeEach
    void setUp() {
        runner = MockInjector.inject(new PipelineJobRunner());
        support = MockInjector.field(runner, "support");
        buildJobMapper = MockInjector.field(runner, "buildJobMapper");
        env = new Env();
        env.setId(3L);
        env.setName("test");
        env.setK8sNamespace("ruoyi-test");
    }

    private BuildJob job() {
        BuildJob job = new BuildJob();
        job.setId(1L);
        job.setBranch("master");
        return job;
    }

    private String replicasOf(BuildJob job) {
        Service service = new Service();
        service.setId(2L);
        service.setCode("ruoyi-auth");
        PipelineExecutionContext context = ReflectionTestUtils.invokeMethod(runner, "buildContext", job, service, env, null);
        return context.getParameters().get("replicas");
    }

    @Test
    void nothingSetMeansOneLikeBefore() {
        // 升级前的数据：新列都为空，行为和以前一样
        BuildJob job = job();
        assertEquals("1", replicasOf(job));
        assertEquals(1, job.getAppliedReplicas());
        verify(buildJobMapper).update(isNull(), any());
    }

    @Test
    void emptyTaskFollowsEnvDefault() {
        env.setDefaultReplicas(3);
        assertEquals("3", replicasOf(job()));
    }

    @Test
    void taskValueOverridesEnvDefault() {
        env.setDefaultReplicas(3);
        BuildJob job = job();
        job.setReplicas(0);
        assertEquals("0", replicasOf(job));
    }

    @Test
    void legacyBuildParameterStillWorks() {
        Map<String, String> legacy = new HashMap<>();
        legacy.put("replicas", "4");
        when(support.parseBuildParamMap(any())).thenReturn(legacy);
        env.setDefaultReplicas(3);
        assertEquals("4", replicasOf(job()));
    }

    @Test
    void taskColumnWinsOverLegacyBuildParameter() {
        Map<String, String> legacy = new HashMap<>();
        legacy.put("replicas", "4");
        when(support.parseBuildParamMap(any())).thenReturn(legacy);
        BuildJob job = job();
        job.setReplicas(2);
        assertEquals("2", replicasOf(job));
    }

    @Test
    void rerunOnTheSameRecordKeepsTheRecordedValue() {
        // 第一次跑用了 2；之后环境、任务都改了，在原记录上重新运行仍是 2，且不再改写记录
        BuildJob job = job();
        job.setAppliedReplicas(2);
        job.setReplicas(5);
        env.setDefaultReplicas(3);
        assertEquals("2", replicasOf(job));
        verify(buildJobMapper, never()).update(isNull(), any());
    }

    @Test
    void recordedValueIsWrittenOnce() {
        BuildJob job = job();
        env.setDefaultReplicas(3);
        replicasOf(job);
        env.setDefaultReplicas(7);
        assertEquals("3", replicasOf(job));
        verify(buildJobMapper, times(1)).update(isNull(), any());
    }
}
