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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 步骤的展示用结果（reportData）：成功和失败时都交给监听器保存，
 * 但不合并给后续步骤当输入；回滚时测试、代码扫描步骤跳过。
 */
class NativePipelineExecutorReportDataTest {

    @TempDir
    Path tempDir;

    private static class ScriptedExecutor implements StepExecutor {
        final String type;
        final boolean success;
        final Map<String, String> output;
        final Map<String, String> report;
        final List<Map<String, String>> calls = new ArrayList<>();

        ScriptedExecutor(String type, boolean success, Map<String, String> output, Map<String, String> report) {
            this.type = type;
            this.success = success;
            this.output = output;
            this.report = report;
        }

        @Override
        public StepExecutionResult execute(String stepType, Map<String, String> stepParams, PipelineExecutionContext context) {
            calls.add(new HashMap<>(stepParams));
            StepExecutionResult r = new StepExecutionResult();
            r.setSuccess(success);
            r.setErrorMessage(success ? null : "测试不通过");
            r.setOutputData(output);
            r.setReportData(report);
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
        final Map<Integer, String> skipped = new HashMap<>();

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

        @Override
        public void onStageSkipped(int stepOrder, String reason) {
            skipped.put(stepOrder, reason);
        }
    }

    private static PipelineStepDTO step(int order, String type) {
        PipelineStepDTO s = new PipelineStepDTO();
        s.setOrder(order);
        s.setStepType(type);
        s.setStepName(type);
        return s;
    }

    private static Map<String, String> map(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private PipelineExecutionResult run(List<StepExecutor> executors, List<PipelineStepDTO> steps,
                                        RecordingListener listener, Map<String, String> params) {
        NativePipelineExecutor executor = new NativePipelineExecutor();
        ReflectionTestUtils.setField(executor, "stepExecutors", executors);
        NodeCommandHelper helper = new NodeCommandHelper();
        helper.setAllowLocalExecution(true);
        ReflectionTestUtils.setField(executor, "nodeCommandHelper", helper);
        PipelineDTO pipeline = new PipelineDTO();
        pipeline.setSteps(steps);
        PipelineExecutionContext context = new PipelineExecutionContext();
        context.setExecutionId("report-" + System.nanoTime());
        context.setWorkspace(tempDir.resolve("ws").toString());
        context.setStageListener(listener);
        context.setOptions(new PipelineExecutionContext.ExecutionOptions());
        context.setParameters(params);
        return executor.execute(pipeline, context);
    }

    @Test
    void successfulStepSavesOutputsAndReportButNextStepOnlySeesOutputs() {
        ScriptedExecutor test = new ScriptedExecutor("t", true, map("out", "1"), map("report.kind", "test", "report.total", "3"));
        ScriptedExecutor next = new ScriptedExecutor("n", true, null, null);
        RecordingListener listener = new RecordingListener();

        PipelineExecutionResult result = run(Arrays.<StepExecutor>asList(test, next),
                Arrays.asList(step(1, "t"), step(2, "n")), listener, null);

        assertTrue(Boolean.TRUE.equals(result.getSuccess()), result.getErrorMessage());
        assertEquals(map("out", "1", "report.kind", "test", "report.total", "3"), listener.outputs.get(1),
                "成功时保存 outputData 加 reportData");
        assertEquals("1", next.calls.get(0).get("out"));
        assertFalse(next.calls.get(0).containsKey("report.kind"), "reportData 不合并给后续步骤");
    }

    @Test
    void failedStepStillSavesReport() {
        ScriptedExecutor test = new ScriptedExecutor("t", false, map("out", "1"), map("report.kind", "test", "report.failed", "2"));
        ScriptedExecutor next = new ScriptedExecutor("n", true, null, null);
        RecordingListener listener = new RecordingListener();

        PipelineExecutionResult result = run(Arrays.<StepExecutor>asList(test, next),
                Arrays.asList(step(1, "t"), step(2, "n")), listener, null);

        assertFalse(Boolean.TRUE.equals(result.getSuccess()));
        assertEquals(map("report.kind", "test", "report.failed", "2"), listener.outputs.get(1),
                "失败时只保存 reportData，outputData 不保存");
        assertTrue(next.calls.isEmpty(), "失败后不再执行后面的步骤");
    }

    @Test
    void failedStepWithoutReportSavesNothing() {
        ScriptedExecutor build = new ScriptedExecutor("b", false, map("out", "1"), null);
        RecordingListener listener = new RecordingListener();

        run(Arrays.<StepExecutor>asList(build), Arrays.asList(step(1, "b")), listener, null);

        assertNull(listener.outputs.get(1), "现有步骤失败时的行为不变：不保存输出");
    }

    @Test
    void rollbackSkipsTestAndCodeScanSteps() {
        ScriptedExecutor deploy = new ScriptedExecutor("deploy", true, null, null);
        RecordingListener listener = new RecordingListener();

        run(Arrays.<StepExecutor>asList(deploy),
                Arrays.asList(step(1, "test"), step(2, "code_scan"), step(3, "deploy"), step(4, "test")),
                listener, map("rollback", "true", "imageFullName", "reg/app:old"));

        assertEquals(Arrays.asList(3), listener.started, "回滚只执行部署");
        assertEquals(3, listener.skipped.size(), "CI 和 CD 阶段的测试、代码扫描都跳过: " + listener.skipped);
        assertTrue(NativePipelineExecutor.isCiOnlyStep("test"));
        assertTrue(NativePipelineExecutor.isCiOnlyStep("code_scan"));
    }
}
