package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.integration.git.GitCredentialService;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.PipelineNodeKind;
import com.opsflow.integration.pipeline.step.StepExecutionResult;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.EnumSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 测试步骤（CI、CD 两个阶段共用）：按代码来源准备目录 → 执行测试命令 → 取回 JUnit 报告汇总 → 判定。
 * 约定见 quality-steps-api.md §1.1、§2.2。
 */
class TestStepExecutorTest {

    private static final String PASSING = "<testsuite><testcase classname=\"A\" name=\"a\"/><testcase classname=\"A\" name=\"b\"/></testsuite>";
    private static final String FAILING = "<testsuite><testcase classname=\"A\" name=\"a\"/>"
            + "<testcase classname=\"A\" name=\"b\"><failure message=\"boom\"/></testcase>"
            + "<testcase classname=\"A\" name=\"c\"><error message=\"npe\"/></testcase></testsuite>";

    private TestStepExecutor executor;
    private NodeCommandHelper node;
    private GitCredentialService git;
    private PipelineExecutionContext context;

    @BeforeEach
    void setUp() {
        executor = MockInjector.inject(new TestStepExecutor());
        node = MockInjector.field(executor, "nodeCommandHelper");
        git = MockInjector.field(executor, "gitCredentialService");
        context = StepTestSupport.context();
        when(node.captureOnBuildNode(any(PipelineExecutionContext.class), startsWith("ls -A"), anyString()))
                .thenReturn(StepTestSupport.ok("pom.xml\n"));
    }

    private static String collected(String... nameAndXml) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < nameAndXml.length; i += 2) {
            out.append("__OPSFLOW_REPORT_FILE__").append(nameAndXml[i]).append('\n')
                    .append(Base64.getEncoder().encodeToString(nameAndXml[i + 1].getBytes(StandardCharsets.UTF_8)))
                    .append('\n');
        }
        return out.toString();
    }

    private void commandResult(NodeCommandHelper.CommandResult result) {
        when(node.runOnBuildNode(any(PipelineExecutionContext.class), anyString(), anyString())).thenReturn(result);
    }

    private void reports(String output) {
        when(node.captureOnBuildNode(any(PipelineExecutionContext.class), contains("__OPSFLOW_REPORT_FILE__"), anyString()))
                .thenReturn(StepTestSupport.ok(output));
    }

    @Test
    void declaresTypeAndBuildNode() {
        assertTrue(executor.supports("test"));
        assertFalse(executor.supports("build"));
        assertEquals(EnumSet.of(PipelineNodeKind.BUILD), executor.requiredNodeKinds());
    }

    @Test
    void passingTestsInWorkspaceWithReports() {
        commandResult(StepTestSupport.ok("BUILD SUCCESS"));
        reports(collected("./target/surefire-reports/TEST-A.xml", PASSING));

        StepExecutionResult r = executor.execute("test", StepTestSupport.params(
                "testCommand", "mvn -B test -Dsvc=${serviceName}",
                "reportPaths", "**/target/surefire-reports/TEST-*.xml"), context);

        assertTrue(r.getSuccess(), r.getErrorMessage());
        ArgumentCaptor<String> cmd = ArgumentCaptor.forClass(String.class);
        verify(node).runOnBuildNode(any(PipelineExecutionContext.class), cmd.capture(), eq(StepTestSupport.WORKSPACE));
        assertEquals("mvn -B test -Dsvc=ruoyi-vue", cmd.getValue(), "平台变量要替换");
        Map<String, String> data = r.getReportData();
        assertEquals("test", data.get("report.kind"));
        assertEquals("fail", data.get("report.mode"));
        assertEquals("2", data.get("report.total"));
        assertEquals("0", data.get("report.failed"));
        assertEquals("1", data.get("report.files"));
    }

    @Test
    void failuresInReportFailTheStepEvenWhenExitCodeIsZero() {
        commandResult(StepTestSupport.ok("done"));
        reports(collected("./r/junit.xml", FAILING));

        StepExecutionResult r = executor.execute("test", StepTestSupport.params(
                "testCommand", "pytest", "reportPaths", "r/junit.xml"), context);

        assertFalse(r.getSuccess());
        assertTrue(r.getErrorMessage().contains("失败 2"), r.getErrorMessage());
        assertEquals("2", r.getReportData().get("report.failed"));
        assertTrue(r.getReportData().get("report.failedCases").contains("boom"));
    }

    @Test
    void warnModeKeepsGoing() {
        commandResult(StepTestSupport.failed(1, "1 failed", null));
        reports(collected("./r/junit.xml", FAILING));

        StepExecutionResult r = executor.execute("test", StepTestSupport.params(
                "testCommand", "pytest", "reportPaths", "r/junit.xml", "failMode", "warn"), context);

        assertTrue(r.getSuccess(), "只提示不中断");
        assertEquals("warn", r.getReportData().get("report.mode"));
        assertEquals("2", r.getReportData().get("report.failed"));
    }

    @Test
    void noReportPathsOnlyExitCode() {
        commandResult(StepTestSupport.failed(3, "FAIL", null));

        StepExecutionResult r = executor.execute("test", StepTestSupport.params("testCommand", "go test ./..."), context);

        assertFalse(r.getSuccess());
        assertTrue(r.getErrorMessage().contains("退出码 3"), r.getErrorMessage());
        assertNull(r.getReportData().get("report.total"));
        assertEquals("false", r.getReportData().get("report.reportsMissing"));
        verify(node, never()).captureOnBuildNode(any(PipelineExecutionContext.class), contains("__OPSFLOW_REPORT_FILE__"), anyString());
    }

    @Test
    void missingReportsDoNotFailAPassingRun() {
        commandResult(StepTestSupport.ok("ok"));
        reports("");

        StepExecutionResult r = executor.execute("test", StepTestSupport.params(
                "testCommand", "npm test", "reportPaths", "reports/*.xml"), context);

        assertTrue(r.getSuccess(), r.getErrorMessage());
        assertEquals("true", r.getReportData().get("report.reportsMissing"));
        assertEquals("0", r.getReportData().get("report.files"));
    }

    @Test
    void emptyWorkspaceFailsWithHintForCdOnlyPipelines() {
        when(node.captureOnBuildNode(any(PipelineExecutionContext.class), startsWith("ls -A"), anyString()))
                .thenReturn(StepTestSupport.ok(""));

        StepExecutionResult r = executor.execute("test", StepTestSupport.params("testCommand", "pytest"), context);

        assertFalse(r.getSuccess());
        assertTrue(r.getErrorMessage().contains("测试仓库"), r.getErrorMessage());
        verify(node, never()).runOnBuildNode(any(PipelineExecutionContext.class), anyString(), anyString());
    }

    @Test
    void gitSourceSyncsTestRepoNextToWorkspace() {
        when(git.buildCredentialStoreLine("https://git.example.com/qa/api-tests.git", null))
                .thenReturn("https://oauth2:secret-token@git.example.com");
        when(node.runOnBuildNode(any(PipelineExecutionContext.class), contains("clone --no-checkout")))
                .thenReturn(StepTestSupport.ok("__OPSFLOW_TEST_REPO_COMMIT__=abc123"));
        commandResult(StepTestSupport.ok("ok"));
        context.getParameters().put("imageTag", "v1.2.0");

        StepExecutionResult r = executor.execute("test", StepTestSupport.params(
                "codeSource", "git",
                "testRepo", "https://git.example.com/qa/api-tests.git",
                "testBranch", "${imageTag}",
                "testCommand", "pytest --target-env=${namespace}"), context);

        assertTrue(r.getSuccess(), r.getErrorMessage());
        ArgumentCaptor<String> sync = ArgumentCaptor.forClass(String.class);
        verify(node).runOnBuildNode(any(PipelineExecutionContext.class), sync.capture());
        assertTrue(sync.getValue().contains("\"$HOME/opsflow/ruoyi-vue/dev/master-tests\""), sync.getValue());
        assertTrue(sync.getValue().contains("'refs/remotes/origin/v1.2.0'"), "分支支持平台变量: " + sync.getValue());
        verify(node).runOnBuildNode(any(PipelineExecutionContext.class), eq("pytest --target-env=dev"),
                eq(StepTestSupport.WORKSPACE + "-tests"));
        verify(node, never()).captureOnBuildNode(any(PipelineExecutionContext.class), startsWith("ls -A"), anyString());
        assertFalse(String.valueOf(r.getLog()).contains("secret-token"));
    }

    @Test
    void gitSourceRejectsLocalRepoAndMissingRepo() {
        StepExecutionResult local = executor.execute("test", StepTestSupport.params(
                "codeSource", "git", "testRepo", "file:///etc", "testCommand", "pytest"), context);
        assertFalse(local.getSuccess());
        StepExecutionResult missing = executor.execute("test", StepTestSupport.params(
                "codeSource", "git", "testCommand", "pytest"), context);
        assertFalse(missing.getSuccess());
        assertTrue(missing.getErrorMessage().contains("测试仓库地址不能为空"), missing.getErrorMessage());
        verify(node, never()).runOnBuildNode(any(PipelineExecutionContext.class), anyString());
    }

    @Test
    void noneSourceUsesTempDirAndRemovesIt() {
        when(node.captureOnBuildNode(any(PipelineExecutionContext.class), eq("mktemp -d"), isNull()))
                .thenReturn(StepTestSupport.ok("/tmp/tmp.AbC123\n"));
        commandResult(StepTestSupport.ok("ok"));

        StepExecutionResult r = executor.execute("test", StepTestSupport.params(
                "codeSource", "none", "testCommand", "newman run https://example.com/c.json"), context);

        assertTrue(r.getSuccess(), r.getErrorMessage());
        verify(node).runOnBuildNode(any(PipelineExecutionContext.class), anyString(), eq("/tmp/tmp.AbC123"));
        verify(node).captureOnBuildNode(any(PipelineExecutionContext.class), eq("rm -rf '/tmp/tmp.AbC123'"), isNull());
    }

    @Test
    void unsafeVariableValueIsRejectedBeforeRunning() {
        context.getEnvironment().setName("开发 环境");

        StepExecutionResult r = executor.execute("test", StepTestSupport.params("testCommand", "pytest --env ${env}"), context);

        assertFalse(r.getSuccess());
        assertTrue(r.getErrorMessage().contains("${env}"), r.getErrorMessage());
        verify(node, never()).runOnBuildNode(any(PipelineExecutionContext.class), anyString(), anyString());
    }

    @Test
    void badConfigIsRejected() {
        assertFalse(executor.execute("test", StepTestSupport.params(), context).getSuccess());
        assertFalse(executor.execute("test", StepTestSupport.params("testCommand", "x", "codeSource", "svn"), context).getSuccess());
        assertFalse(executor.execute("test", StepTestSupport.params("testCommand", "x", "reportPaths", "/etc/*.xml"), context).getSuccess());
        verify(node, never()).runOnBuildNode(any(PipelineExecutionContext.class), anyString(), anyString());
    }
}
