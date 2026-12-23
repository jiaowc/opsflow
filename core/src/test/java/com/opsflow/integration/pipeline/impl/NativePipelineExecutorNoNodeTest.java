package com.opsflow.integration.pipeline.impl;

import com.opsflow.api.dto.PipelineDTO;
import com.opsflow.api.dto.PipelineStepDTO;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.PipelineExecutionResult;
import com.opsflow.integration.pipeline.PipelineNodeKind;
import com.opsflow.integration.pipeline.PipelineStageListener;
import com.opsflow.integration.pipeline.step.StepExecutionResult;
import com.opsflow.integration.pipeline.step.StepExecutor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Path;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 步骤需要的节点（构建 / 部署）在模版里没选时，分发处直接判失败，不调用执行器：
 * 执行器里各自的「没节点就在平台本机执行 / 平台直连集群」分支都不会走到。
 */
class NativePipelineExecutorNoNodeTest {

    @TempDir
    Path tempDir;

    /** 记录是否被调用的执行器；需要的节点种类由构造参数指定 */
    private static class CountingExecutor implements StepExecutor {
        final String type;
        final Set<PipelineNodeKind> kinds;
        final AtomicInteger calls = new AtomicInteger();

        CountingExecutor(String type, Set<PipelineNodeKind> kinds) {
            this.type = type;
            this.kinds = kinds;
        }

        @Override
        public StepExecutionResult execute(String stepType, Map<String, String> stepParams, PipelineExecutionContext context) {
            calls.incrementAndGet();
            StepExecutionResult r = new StepExecutionResult();
            r.setSuccess(true);
            return r;
        }

        @Override
        public boolean supports(String stepType) {
            return type.equals(stepType);
        }

        @Override
        public Set<PipelineNodeKind> requiredNodeKinds() {
            return kinds;
        }
    }

    private static class RecordingListener implements PipelineStageListener {
        final Map<Integer, String> errors = new HashMap<>();
        final Map<Integer, String> logs = new HashMap<>();

        @Override
        public void onStageStart(int stepOrder, String stepType, String stepName) {
        }

        @Override
        public void onStageLog(int stepOrder, String chunk) {
        }

        @Override
        public void onStageComplete(int stepOrder, boolean success, String log, String errorMessage, long durationMs) {
            if (!success) {
                errors.put(stepOrder, errorMessage);
                logs.put(stepOrder, log);
            }
        }
    }

    private PipelineExecutionResult run(NodeCommandHelper helper, CountingExecutor stepExecutor, RecordingListener listener) {
        NativePipelineExecutor executor = new NativePipelineExecutor();
        ReflectionTestUtils.setField(executor, "stepExecutors", Collections.singletonList(stepExecutor));
        ReflectionTestUtils.setField(executor, "nodeCommandHelper", helper);

        PipelineStepDTO step = new PipelineStepDTO();
        step.setOrder(1);
        step.setStepType(stepExecutor.type);
        step.setStepName("拉取代码");
        PipelineDTO pipeline = new PipelineDTO();
        pipeline.setSteps(Collections.singletonList(step));

        PipelineExecutionContext context = new PipelineExecutionContext();
        context.setExecutionId("no-node-" + System.nanoTime());
        context.setWorkspace(tempDir.resolve("ws").toString());
        context.setStageListener(listener);
        PipelineExecutionContext.ExecutionOptions options = new PipelineExecutionContext.ExecutionOptions();
        options.setPipelineName("backend-pipeline");
        context.setOptions(options);
        return executor.execute(pipeline, context);
    }

    @Test
    void stepNeedingBuildNodeFailsWithoutCallingExecutor() {
        CountingExecutor checkout = new CountingExecutor("checkout", EnumSet.of(PipelineNodeKind.BUILD));
        RecordingListener listener = new RecordingListener();

        PipelineExecutionResult result = run(new NodeCommandHelper(), checkout, listener);

        assertFalse(Boolean.TRUE.equals(result.getSuccess()));
        assertEquals(0, checkout.calls.get(), "没选节点不能调用执行器");
        assertTrue(result.getErrorMessage().contains("流水线模版「backend-pipeline」没有选择构建节点"), result.getErrorMessage());
        assertTrue(listener.errors.get(1).contains("没有选择构建节点"), String.valueOf(listener.errors));
        assertTrue(listener.logs.get(1).contains("没有选择构建节点"), "阶段日志里也要写原因: " + listener.logs);
    }

    @Test
    void stepNeedingDeployNodeFailsWithoutCallingExecutor() {
        CountingExecutor deploy = new CountingExecutor("deploy", EnumSet.of(PipelineNodeKind.DEPLOY));

        PipelineExecutionResult result = run(new NodeCommandHelper(), deploy, new RecordingListener());

        assertEquals(0, deploy.calls.get());
        assertTrue(result.getErrorMessage().contains("没有选择部署节点"), result.getErrorMessage());
    }

    @Test
    void stepNeedingNoNodeStillRuns() {
        CountingExecutor notify = new CountingExecutor("notify", EnumSet.noneOf(PipelineNodeKind.class));

        PipelineExecutionResult result = run(new NodeCommandHelper(), notify, new RecordingListener());

        assertEquals(1, notify.calls.get());
        assertTrue(Boolean.TRUE.equals(result.getSuccess()), result.getErrorMessage());
    }

    @Test
    void allowLocalExecutionCallsExecutorAsBefore() {
        NodeCommandHelper helper = new NodeCommandHelper();
        helper.setAllowLocalExecution(true);
        CountingExecutor checkout = new CountingExecutor("checkout", EnumSet.of(PipelineNodeKind.BUILD));

        PipelineExecutionResult result = run(helper, checkout, new RecordingListener());

        assertEquals(1, checkout.calls.get());
        assertTrue(Boolean.TRUE.equals(result.getSuccess()), result.getErrorMessage());
    }
}
