package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.integration.pipeline.ArtifactCollector;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.step.StepExecutionResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.opsflow.integration.pipeline.step.impl.StepTestSupport.WORKSPACE;
import static com.opsflow.integration.pipeline.step.impl.StepTestSupport.failed;
import static com.opsflow.integration.pipeline.step.impl.StepTestSupport.ok;
import static com.opsflow.integration.pipeline.step.impl.StepTestSupport.params;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 构建步骤设了 collectArtifact 时，构建成功后再执行一段「收集产物」命令，按服务的「构建产物」选 jar。
 */
class BuildStepExecutorCollectArtifactTest {

    private NodeCommandHelper nodeCommandHelper;
    private BuildStepExecutor executor;
    private PipelineExecutionContext context;
    private List<String> commands;
    private Map<Integer, NodeCommandHelper.CommandResult> results;

    @BeforeEach
    void setUp() {
        nodeCommandHelper = mock(NodeCommandHelper.class);
        executor = new BuildStepExecutor();
        ReflectionTestUtils.setField(executor, "nodeCommandHelper", nodeCommandHelper);
        context = StepTestSupport.context();
        commands = new ArrayList<>();
        results = new HashMap<>();
        when(nodeCommandHelper.describeBuildNode(any())).thenReturn("build-1");
        when(nodeCommandHelper.runOnBuildNode(any(), anyString(), eq(WORKSPACE))).thenAnswer(invocation -> {
            commands.add(invocation.getArgument(1));
            NodeCommandHelper.CommandResult configured = results.get(commands.size() - 1);
            return configured != null ? configured : ok("");
        });
    }

    @Test
    void withoutCollectArtifactOnlyTheBuildCommandRuns() {
        StepExecutionResult result = executor.execute("build",
                params("buildCommand", "mvn clean package -DskipTests"), context);

        assertTrue(result.getSuccess());
        assertEquals(1, commands.size(), "老步骤（没有 collectArtifact）行为不变");
        assertFalse(result.getLog().contains("收集产物"));
    }

    @Test
    void collectsTheServicesArtifactAfterABuild() {
        context.getService().setArtifactPath("ruoyi-auth");
        results.put(1, ok("选用 jar: ruoyi-auth/target/ruoyi-auth.jar -> target/app.jar\n"));

        StepExecutionResult result = executor.execute("build",
                params("buildCommand", "set -e; mvn clean package -DskipTests", "collectArtifact", "target/app.jar"), context);

        assertTrue(result.getSuccess(), result.getErrorMessage());
        assertEquals(2, commands.size());
        assertEquals("set -e; mvn clean package -DskipTests", commands.get(0));
        assertEquals(ArtifactCollector.buildCommand("ruoyi-auth", "target/app.jar"), commands.get(1));
        assertTrue(result.getLog().contains("收集产物"), result.getLog());
        assertTrue(result.getLog().contains("ruoyi-auth"), result.getLog());
        assertTrue(result.getLog().contains("选用 jar: ruoyi-auth/target/ruoyi-auth.jar"), result.getLog());
    }

    @Test
    void withoutArtifactPathTheLogSaysAutomatic() {
        StepExecutionResult result = executor.execute("build",
                params("buildCommand", "mvn package", "collectArtifact", "target/app.jar"), context);

        assertTrue(result.getSuccess());
        assertEquals(ArtifactCollector.buildCommand(null, "target/app.jar"), commands.get(1));
        assertTrue(result.getLog().contains("未填写，自动选择"), result.getLog());
    }

    @Test
    void failedBuildDoesNotCollect() {
        results.put(0, failed(1, "BUILD FAILURE\n", null));

        StepExecutionResult result = executor.execute("build",
                params("buildCommand", "mvn package", "collectArtifact", "target/app.jar"), context);

        assertFalse(result.getSuccess());
        assertEquals(1, commands.size());
        assertEquals("构建失败，退出码: 1", result.getErrorMessage());
    }

    @Test
    void collectFailureReportsTheReasonFromTheScript() {
        String reason = "仓库里有 7 个可运行的 jar：a.jar、b.jar，无法确定本服务用哪一个。";
        results.put(1, failed(1, "x\n" + ArtifactCollector.ERROR_MARK + reason + "\n", "命令退出码 1"));

        StepExecutionResult result = executor.execute("build",
                params("buildCommand", "mvn package", "collectArtifact", "target/app.jar"), context);

        assertFalse(result.getSuccess());
        assertEquals(reason, result.getErrorMessage());
        assertTrue(result.getLog().contains(reason), result.getLog());
    }

    @Test
    void collectFailureWithoutAReasonFallsBack() {
        results.put(1, failed(2, "", null));

        StepExecutionResult result = executor.execute("build",
                params("buildCommand", "mvn package", "collectArtifact", "target/app.jar"), context);

        assertFalse(result.getSuccess());
        assertEquals("收集产物失败，退出码: 2", result.getErrorMessage());
    }

    @Test
    void invalidArtifactPathFailsWithoutRunningTheCollectCommand() {
        context.getService().setArtifactPath("../x; rm -rf ~");

        StepExecutionResult result = executor.execute("build",
                params("buildCommand", "mvn package", "collectArtifact", "target/app.jar"), context);

        assertFalse(result.getSuccess());
        assertEquals(0, commands.size(), "构建前就校验，不白跑一次构建");
        assertTrue(result.getErrorMessage().startsWith("构建产物"), result.getErrorMessage());
    }

    @Test
    void invalidCollectTargetFails() {
        StepExecutionResult result = executor.execute("build",
                params("buildCommand", "mvn package", "collectArtifact", "/tmp/app.jar"), context);

        assertFalse(result.getSuccess());
        assertEquals(0, commands.size());
        assertTrue(result.getErrorMessage().contains("收集产物"), result.getErrorMessage());
    }
}
