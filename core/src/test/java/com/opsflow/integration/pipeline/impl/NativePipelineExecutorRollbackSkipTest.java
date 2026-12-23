package com.opsflow.integration.pipeline.impl;

import com.opsflow.api.dto.PipelineDTO;
import com.opsflow.api.dto.PipelineStepDTO;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.PipelineStageListener;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 回滚只跑 CD 步骤：被跳过的 CI 步骤要标成「已跳过」，不能一直停在等待中 */
class NativePipelineExecutorRollbackSkipTest {

    @TempDir
    Path tempDir;

    private static class RecordingListener implements PipelineStageListener {
        final List<Integer> started = new ArrayList<>();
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

    @Test
    void rollbackMarksCiStepsSkipped() {
        NativePipelineExecutor executor = new NativePipelineExecutor();
        PipelineDTO pipeline = new PipelineDTO();
        List<PipelineStepDTO> steps = new ArrayList<>();
        steps.add(step(1, "checkout"));
        steps.add(step(2, "docker_build"));
        pipeline.setSteps(steps);

        RecordingListener listener = new RecordingListener();
        PipelineExecutionContext context = new PipelineExecutionContext();
        context.setExecutionId("rollback-1");
        context.setWorkspace(tempDir.resolve("ws").toString());
        context.setStageListener(listener);
        Map<String, String> params = new HashMap<>();
        params.put("rollback", "true");
        params.put("imageFullName", "reg.example.com/app/order:A");
        context.setParameters(params);

        executor.execute(pipeline, context);

        assertEquals(Collections.emptyList(), listener.started, "CI 步骤不执行");
        assertEquals(2, listener.skipped.size(), "两个 CI 步骤都标成已跳过: " + listener.skipped);
        assertTrue(listener.skipped.get(1).contains("reg.example.com/app/order:A"), listener.skipped.get(1));
    }

    @Test
    void ciOnlyStepTypes() {
        for (String t : java.util.Arrays.asList("checkout", "BUILD", " docker_build ", "push-image", "clean_workspace")) {
            assertTrue(NativePipelineExecutor.isCiOnlyStep(t), t);
        }
        for (String t : java.util.Arrays.asList("deploy", "check_deploy", "render_template", null)) {
            org.junit.jupiter.api.Assertions.assertFalse(NativePipelineExecutor.isCiOnlyStep(t), String.valueOf(t));
        }
    }
}
