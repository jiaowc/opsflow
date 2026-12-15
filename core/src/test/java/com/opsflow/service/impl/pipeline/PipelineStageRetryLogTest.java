package com.opsflow.service.impl.pipeline;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.dao.mapper.BuildJobStageMapper;
import com.opsflow.dao.model.BuildJobStage;
import com.opsflow.integration.pipeline.PipelineStageListener;
import com.opsflow.integration.pipeline.StageLogStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 在原记录上重新运行时，阶段日志接在上次的后面写，上次的失败日志保留；
 * 每步成功后的输出存进阶段记录（不存密码类字段），重跑时交给后面的步骤。
 */
class PipelineStageRetryLogTest {

    private static final long JOB_ID = 7L;

    @TempDir
    Path tempDir;

    private StageLogStore stageLogStore;
    private PipelineJobRunner runner;
    private Map<Integer, BuildJobStage> stages;
    private BuildJobStage stage;

    @BeforeEach
    void setUp() throws Exception {
        stageLogStore = new StageLogStore();
        ReflectionTestUtils.setField(stageLogStore, "logDir", tempDir.resolve("logs").toString());
        stageLogStore.init();
        runner = new PipelineJobRunner();
        ReflectionTestUtils.setField(runner, "stageLogStore", stageLogStore);
        ReflectionTestUtils.setField(runner, "buildJobStageMapper", mock(BuildJobStageMapper.class));
        stage = new BuildJobStage();
        stage.setId(70L);
        stage.setBuildJobId(JOB_ID);
        stage.setStepOrder(1);
        stage.setStatus("PENDING");
        stages = new LinkedHashMap<>();
        stages.put(1, stage);
    }

    private PipelineStageListener listener(boolean retryRun) {
        return ReflectionTestUtils.invokeMethod(runner, "buildStageListener", stages, retryRun);
    }

    private String readLog() {
        StageLogStore.ReadResult read = stageLogStore.readFromOffset(stage.getLogPath(), 0, 1024 * 1024);
        return read.getContent();
    }

    @Test
    void retryKeepsThePreviousAttemptAndAppendsTheNewOne() {
        PipelineStageListener first = listener(false);
        first.onStageStart(1, "push_image", "上传镜像");
        first.onStageLog(1, "unauthorized: project dev not found\n");
        first.onStageComplete(1, false, null, "推送失败", 10L);
        stageLogStore.append(stage.getLogPath(), "\n==== 第 2 次执行（admin 于 2026-12-09 10:00 从第 1 步「上传镜像」重新运行）====\n");

        PipelineStageListener retry = listener(true);
        retry.onStageStart(1, "push_image", "上传镜像");
        retry.onStageLog(1, "pushed ok\n");
        retry.onStageComplete(1, true, null, null, 20L);

        String log = readLog();
        assertTrue(log.contains("project dev not found"), log);
        assertTrue(log.contains("[错误] 推送失败"), log);
        assertTrue(log.contains("第 2 次执行"), log);
        assertTrue(log.indexOf("pushed ok") > log.indexOf("第 2 次执行"), log);
        assertEquals("SUCCESS", stage.getStatus());
    }

    @Test
    void stepReturningItsWholeLogOnlyReplacesTheCurrentAttempt() {
        PipelineStageListener first = listener(false);
        first.onStageStart(1, "build", "编译");
        first.onStageComplete(1, false, "第一次的整段日志\n", "编译失败", 10L);

        PipelineStageListener retry = listener(true);
        retry.onStageStart(1, "build", "编译");
        retry.onStageComplete(1, false, "[错误] 第二次的整段日志\n", "第二次失败", 10L);

        String log = readLog();
        assertTrue(log.contains("第一次的整段日志"), log);
        assertTrue(log.contains("第二次的整段日志"), log);
    }

    @Test
    void normalRunStillOverwritesTheLog() {
        PipelineStageListener first = listener(false);
        first.onStageStart(1, "build", "编译");
        first.onStageComplete(1, false, "旧日志\n", "失败", 10L);

        PipelineStageListener again = listener(false);
        again.onStageStart(1, "build", "编译");
        again.onStageComplete(1, true, "新日志\n", null, 10L);

        String log = readLog();
        assertFalse(log.contains("旧日志"), log);
    }

    @Test
    void outputsAreSavedWithoutSecrets() throws Exception {
        PipelineStageListener l = listener(false);
        Map<String, String> outputs = new HashMap<>();
        outputs.put("imageFullName", "harbor/dev/demo:1");
        outputs.put("registryPassword", "x");
        outputs.put("accessToken", "y");
        outputs.put("clientSecret", "z");

        l.onStageOutputs(1, outputs);

        Map<String, String> saved = new ObjectMapper().readValue(stage.getOutputData(),
                new TypeReference<Map<String, String>>() {});
        assertEquals("harbor/dev/demo:1", saved.get("imageFullName"));
        assertEquals(1, saved.size(), "含 password / token / secret 的字段不存: " + saved);
    }

    @Test
    void emptyOutputsAreSavedAsEmptyObject() {
        listener(false).onStageOutputs(1, new HashMap<>());
        assertEquals("{}", stage.getOutputData());
    }
}
