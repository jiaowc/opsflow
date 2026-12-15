package com.opsflow.integration.pipeline.impl;

import com.opsflow.api.dto.PipelineDTO;
import com.opsflow.api.dto.PipelineStepDTO;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.PipelineExecutionResult;
import com.opsflow.integration.pipeline.PipelineStageListener;
import com.opsflow.integration.pipeline.step.StepExecutionResult;
import com.opsflow.integration.pipeline.step.StepExecutor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 从第 N 步重新运行：前面的步骤不执行、也不回调阶段监听（阶段记录保持原样），
 * 前面步骤保存下来的输出作为初始输出传给后面的步骤；每步成功后把输出交给监听器保存。
 */
class NativePipelineExecutorResumeTest {

    @TempDir
    Path tempDir;

    /** 记录收到的参数，并输出 out-<类型>=<类型> */
    private static class RecordingExecutor implements StepExecutor {
        final String type;
        final List<Map<String, String>> calls = new ArrayList<>();

        RecordingExecutor(String type) {
            this.type = type;
        }

        @Override
        public StepExecutionResult execute(String stepType, Map<String, String> stepParams, PipelineExecutionContext context) {
            calls.add(new HashMap<>(stepParams));
            StepExecutionResult r = new StepExecutionResult();
            r.setSuccess(true);
            Map<String, String> out = new HashMap<>();
            out.put("out-" + type, type);
            r.setOutputData(out);
            return r;
        }

        @Override
        public boolean supports(String stepType) {
            return type.equals(stepType);
        }
    }

    private static class RecordingListener implements PipelineStageListener {
        final List<Integer> started = new ArrayList<>();
        final Map<Integer, Map<String, String>> outputs = new HashMap<>();

        @Override
        public void onStageStart(int stepOrder, String stepType, String stepName) {
            started.add(stepOrder);
        }

        @Override
        public void onStageLog(int stepOrder, String chunk) {
        }

        @Override
        public void onStageComplete(int stepOrder, boolean success, String log, String errorMessage, long durationMs) {
        }

        @Override
        public void onStageOutputs(int stepOrder, Map<String, String> outputData) {
            outputs.put(stepOrder, outputData);
        }
    }

    private static PipelineStepDTO step(int order, String type) {
        PipelineStepDTO s = new PipelineStepDTO();
        s.setOrder(order);
        s.setStepType(type);
        s.setStepName(type);
        return s;
    }

    private PipelineExecutionResult run(List<StepExecutor> executors, RecordingListener listener,
                                        Integer resumeFrom, Map<String, String> initialOutputs) {
        NativePipelineExecutor executor = new NativePipelineExecutor();
        ReflectionTestUtils.setField(executor, "stepExecutors", executors);
        NodeCommandHelper helper = new NodeCommandHelper();
        helper.setAllowLocalExecution(true);
        ReflectionTestUtils.setField(executor, "nodeCommandHelper", helper);
        PipelineDTO pipeline = new PipelineDTO();
        pipeline.setSteps(Arrays.asList(step(1, "a"), step(2, "b"), step(3, "c")));
        PipelineExecutionContext context = new PipelineExecutionContext();
        context.setExecutionId("resume-" + System.nanoTime());
        context.setWorkspace(tempDir.resolve("ws").toString());
        context.setStageListener(listener);
        context.setOptions(new PipelineExecutionContext.ExecutionOptions());
        context.setResumeFromOrder(resumeFrom);
        context.setInitialStepOutputs(initialOutputs);
        return executor.execute(pipeline, context);
    }

    @Test
    void resumeSkipsEarlierStepsAndPassesSavedOutputs() {
        RecordingExecutor a = new RecordingExecutor("a");
        RecordingExecutor b = new RecordingExecutor("b");
        RecordingExecutor c = new RecordingExecutor("c");
        RecordingListener listener = new RecordingListener();
        Map<String, String> saved = new HashMap<>();
        saved.put("imageFullName", "harbor/dev/demo:1");

        PipelineExecutionResult result = run(Arrays.<StepExecutor>asList(a, b, c), listener, 2, saved);

        assertTrue(Boolean.TRUE.equals(result.getSuccess()), result.getErrorMessage());
        assertEquals(0, a.calls.size(), "第 1 步不应再执行");
        assertEquals(1, b.calls.size());
        assertEquals("harbor/dev/demo:1", b.calls.get(0).get("imageFullName"), "前面步骤的输出要传给后面的步骤");
        assertEquals("b", c.calls.get(0).get("out-b"));
        assertEquals(Arrays.asList(2, 3), listener.started, "前面的阶段不回调，保持原样");
        assertEquals("harbor/dev/demo:1", result.getImageFullName(), "沿用的镜像名也要回写到构建记录");
    }

    @Test
    void everySuccessfulStepHandsItsOutputsToTheListener() {
        RecordingListener listener = new RecordingListener();

        run(Arrays.<StepExecutor>asList(new RecordingExecutor("a"), new RecordingExecutor("b"), new RecordingExecutor("c")),
                listener, null, null);

        assertEquals(Arrays.asList(1, 2, 3), listener.started);
        assertEquals("a", listener.outputs.get(1).get("out-a"));
        assertEquals("c", listener.outputs.get(3).get("out-c"));
    }

    @Test
    void stepWithoutOutputsStillReportsAnEmptyMap() {
        // 没有输出的步骤也要记一个空结果，用来区分「升级前没保存输出的老记录」
        RecordingExecutor a = new RecordingExecutor("a") {
            @Override
            public StepExecutionResult execute(String stepType, Map<String, String> stepParams, PipelineExecutionContext context) {
                StepExecutionResult r = super.execute(stepType, stepParams, context);
                r.setOutputData(null);
                return r;
            }
        };
        RecordingListener listener = new RecordingListener();

        run(Arrays.<StepExecutor>asList(a, new RecordingExecutor("b"), new RecordingExecutor("c")), listener, null, null);

        assertTrue(listener.outputs.containsKey(1));
        assertTrue(listener.outputs.get(1).isEmpty());
    }
}
