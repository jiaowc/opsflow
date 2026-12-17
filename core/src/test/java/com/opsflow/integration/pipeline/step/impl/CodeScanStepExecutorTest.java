package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.integration.credential.ComponentAuthResolver;
import com.opsflow.integration.credential.ResolvedAuth;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.PipelineNodeKind;
import com.opsflow.integration.pipeline.step.StepExecutionResult;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 代码扫描步骤（type=code_scan，只在 CI 阶段）：用 SonarQube 组件的地址和 Token 执行扫描命令，
 * Token 经临时文件进环境变量 SONAR_TOKEN，日志、错误信息、阶段结果里都不出现。约定见 quality-steps-api.md §1.2、§2.3。
 */
class CodeScanStepExecutorTest {

    private static final String TOKEN = "squ_0123456789abcdef";
    private static final String MVN = "mvn -B verify sonar:sonar -Dsonar.host.url=${sonarHostUrl} -Dsonar.projectKey=${serviceName}";

    private CodeScanStepExecutor executor;
    private NodeCommandHelper node;
    private ComponentMapper componentMapper;
    private ComponentAuthResolver authResolver;
    private PipelineExecutionContext context;

    @BeforeEach
    void setUp() {
        executor = MockInjector.inject(new CodeScanStepExecutor());
        node = MockInjector.field(executor, "nodeCommandHelper");
        componentMapper = MockInjector.field(executor, "componentMapper");
        authResolver = MockInjector.field(executor, "componentAuthResolver");
        context = StepTestSupport.context();
        sonar("http://sonar.example.com:9000/", "token", "token", TOKEN);
        when(node.captureOnBuildNode(any(PipelineExecutionContext.class), contains("report-task.txt"), anyString()))
                .thenReturn(StepTestSupport.ok("projectKey=ruoyi-vue\nserverUrl=http://sonar.example.com:9000\n"
                        + "dashboardUrl=http://sonar.example.com:9000/dashboard?id=ruoyi-vue\nceTaskId=AX1\n"));
    }

    private void sonar(String url, String authType, String key, String value) {
        Component component = new Component();
        component.setId(5L);
        component.setType("sonarqube");
        component.setStatus(1);
        component.setUrl(url);
        when(componentMapper.selectById(5L)).thenReturn(component);
        ResolvedAuth auth = new ResolvedAuth();
        auth.setAuthType(authType);
        Map<String, String> config = new HashMap<>();
        if (key != null) {
            config.put(key, value);
        }
        auth.setAuthConfig(config);
        when(authResolver.resolve(component)).thenReturn(auth);
    }

    private void scanResult(NodeCommandHelper.CommandResult result) {
        when(node.runOnBuildNode(any(PipelineExecutionContext.class), anyString(), anyString(), anyCollection()))
                .thenReturn(result);
    }

    private String sentCommand() {
        ArgumentCaptor<String> cmd = ArgumentCaptor.forClass(String.class);
        verify(node).runOnBuildNode(any(PipelineExecutionContext.class), cmd.capture(), eq(StepTestSupport.WORKSPACE), anyCollection());
        return cmd.getValue();
    }

    @Test
    void declaresTypeAndBuildNode() {
        assertTrue(executor.supports("code_scan"));
        assertFalse(executor.supports("test"));
        assertEquals(EnumSet.of(PipelineNodeKind.BUILD), executor.requiredNodeKinds());
    }

    @Test
    void passingGateWithTokenInEnvOnly() {
        scanResult(StepTestSupport.ok("[INFO] QUALITY GATE STATUS: PASSED - View details on http://sonar.example.com:9000/dashboard?id=ruoyi-vue"));

        StepExecutionResult r = executor.execute("code_scan", StepTestSupport.params("componentId", "5", "scanCommand", MVN), context);

        assertTrue(r.getSuccess(), r.getErrorMessage());
        String cmd = sentCommand();
        assertTrue(cmd.contains("export SONAR_TOKEN=\"$(cat \"$OPSFLOW_SECRET_FILE\")\""), cmd);
        assertTrue(cmd.endsWith("mvn -B verify sonar:sonar -Dsonar.host.url=http://sonar.example.com:9000 "
                + "-Dsonar.projectKey=ruoyi-vue -Dsonar.qualitygate.wait=true"), "去掉地址末尾的 /、自动加等待门禁: " + cmd);
        ArgumentCaptor<Collection<String>> secrets = captureSecrets();
        assertTrue(secrets.getValue().contains(TOKEN), "输出脱敏要包含 Token");

        Map<String, String> data = r.getReportData();
        assertEquals("code_scan", data.get("report.kind"));
        assertEquals("OK", data.get("report.gate"));
        assertEquals("ruoyi-vue", data.get("report.projectKey"));
        assertEquals("http://sonar.example.com:9000/dashboard?id=ruoyi-vue", data.get("report.dashboardUrl"));
        assertFalse(String.valueOf(r.getLog()).contains(TOKEN));
        assertFalse(data.toString().contains(TOKEN));
        assertTrue(r.getOutputData() == null || r.getOutputData().isEmpty(), "扫描步骤不给后续步骤传值");
    }

    @SuppressWarnings("unchecked")
    private ArgumentCaptor<Collection<String>> captureSecrets() {
        ArgumentCaptor<Collection<String>> secrets = ArgumentCaptor.forClass((Class) Collection.class);
        verify(node).runOnBuildNode(any(PipelineExecutionContext.class), anyString(), anyString(), secrets.capture());
        return secrets;
    }

    @Test
    void failedGateFailsTheStep() {
        scanResult(StepTestSupport.failed(1, "QUALITY GATE STATUS: FAILED - View details on http://sonar.example.com:9000/dashboard?id=ruoyi-vue",
                "QUALITY GATE STATUS: FAILED"));

        StepExecutionResult r = executor.execute("code_scan", StepTestSupport.params("componentId", "5", "scanCommand", MVN), context);

        assertFalse(r.getSuccess());
        assertTrue(r.getErrorMessage().contains("质量门禁未通过"), r.getErrorMessage());
        assertEquals("ERROR", r.getReportData().get("report.gate"));
        assertEquals("http://sonar.example.com:9000/dashboard?id=ruoyi-vue", r.getReportData().get("report.dashboardUrl"));
    }

    @Test
    void scannerErrorWithoutGateIsUnknown() {
        scanResult(StepTestSupport.failed(2, "Not authorized", null));

        StepExecutionResult r = executor.execute("code_scan", StepTestSupport.params("componentId", "5", "scanCommand", MVN), context);

        assertFalse(r.getSuccess());
        assertTrue(r.getErrorMessage().contains("退出码 2"), r.getErrorMessage());
        assertEquals("UNKNOWN", r.getReportData().get("report.gate"));
    }

    /** 联调问题 M3：失败摘要取 ERROR 行，不取输出开头的 INFO */
    @Test
    void failureSummaryPrefersErrorLines() {
        String out = "04:18:44.729 INFO Scanner configuration file: /opt/sonar-scanner/conf/sonar-scanner.properties\n"
                + "04:18:44.731 INFO Project root configuration file: NONE\n"
                + "04:18:45.902 ERROR Error during SonarScanner CLI execution\n"
                + "04:18:45.903 ERROR Not authorized. Please check the properties sonar.login and sonar.password.\n"
                + "04:18:45.904 INFO EXECUTION FAILURE\n";
        scanResult(StepTestSupport.failed(2, out, out.substring(0, out.indexOf('\n'))));

        StepExecutionResult r = executor.execute("code_scan", StepTestSupport.params("componentId", "5", "scanCommand", MVN), context);

        assertTrue(r.getErrorMessage().startsWith("代码扫描失败，退出码 2"), r.getErrorMessage());
        assertTrue(r.getErrorMessage().contains("Not authorized. Please check the properties"), r.getErrorMessage());
        assertFalse(r.getErrorMessage().contains("Scanner configuration file"), r.getErrorMessage());
        assertFalse(r.getErrorMessage().contains("Error during SonarScanner"), "固定的提示行不算原因: " + r.getErrorMessage());
        assertFalse(r.getErrorMessage().contains("匿名"), "配了 Token 时不给匿名提示");
    }

    @Test
    void mavenBoilerplateErrorLinesAreDropped() {
        String out = "[INFO] Scanning for projects...\n"
                + "[ERROR] No plugin found for prefix 'sonar' in the current project and in the plugin groups [org.apache.maven.plugins] -> [Help 1]\n"
                + "[ERROR] \n"
                + "[ERROR] To see the full stack trace of the errors, re-run Maven with the -e switch.\n"
                + "[ERROR] Re-run Maven using the -X switch to enable full debug logging.\n"
                + "[ERROR] For more information about the errors and possible solutions, please read the following articles:\n"
                + "[ERROR] [Help 1] http://cwiki.apache.org/confluence/display/MAVEN/NoPluginFoundForPrefixException\n";
        scanResult(StepTestSupport.failed(1, out, "[INFO] Scanning for projects..."));

        StepExecutionResult r = executor.execute("code_scan", StepTestSupport.params("componentId", "5", "scanCommand", MVN), context);

        assertTrue(r.getErrorMessage().contains("No plugin found for prefix 'sonar'"), r.getErrorMessage());
        assertFalse(r.getErrorMessage().contains("Re-run Maven"), r.getErrorMessage());
        assertFalse(r.getErrorMessage().contains("cwiki.apache.org"), r.getErrorMessage());
    }

    /** 复测 N2：sonar-scanner 的「Re-run SonarScanner CLI using the -X switch」固定提示不算原因 */
    @Test
    void scannerRerunHintIsDropped() {
        String out = "INFO Scanner configuration file: x\n"
                + "ERROR Not authorized. Please check the properties sonar.login and sonar.password.\n"
                + "ERROR \n"
                + "ERROR Re-run SonarScanner CLI using the -X switch to enable full debug logging.\n";
        scanResult(StepTestSupport.failed(2, out, "INFO Scanner configuration file: x"));

        StepExecutionResult r = executor.execute("code_scan", StepTestSupport.params("componentId", "5", "scanCommand", MVN), context);

        assertTrue(r.getErrorMessage().contains("Not authorized"), r.getErrorMessage());
        assertFalse(r.getErrorMessage().contains("Re-run SonarScanner"), r.getErrorMessage());
    }

    /**
     * 复测 N1：JDK 8 上跑 sonar-maven-plugin 3.11，原因在超长的 Failed to execute goal 行中间，
     * 后面跟 Maven 分隔线和类加载信息；摘要要露出 UnsupportedClassVersionError，并提示 JDK 版本，分隔线等不算原因。
     */
    @Test
    void jdkTooOldReasonIsShownWithHint() {
        String goal = "[ERROR] Failed to execute goal org.sonarsource.scanner.maven:sonar-maven-plugin:3.11.0.3922:sonar (default-cli) on project qs-maven: "
                + "Execution default-cli of goal org.sonarsource.scanner.maven:sonar-maven-plugin:3.11.0.3922:sonar failed: "
                + "An API incompatibility was encountered while executing org.sonarsource.scanner.maven:sonar-maven-plugin:3.11.0.3922:sonar: "
                + "java.lang.UnsupportedClassVersionError: org/sonarsource/scanner/maven/SonarQubeMojo has been compiled by a more recent version "
                + "of the Java Runtime (class file version 55.0), this version of the Java Runtime only recognizes class file versions up to 52.0";
        String out = "[INFO] Scanning for projects...\n" + goal + "\n"
                + "[ERROR] -----------------------------------------------------\n"
                + "[ERROR] realm =    plugin>org.sonarsource.scanner.maven:sonar-maven-plugin:3.11.0.3922\n"
                + "[ERROR] strategy = org.codehaus.plexus.classworlds.strategy.SelfFirstStrategy\n"
                + "[ERROR] urls[0] = file:/root/.m2/repository/org/sonarsource/scanner/maven/sonar-maven-plugin/3.11.0.3922/sonar-maven-plugin-3.11.0.3922.jar\n"
                + "[ERROR] Number of foreign imports: 1\n"
                + "[ERROR] import: Entry[import  from realm ClassRealm[maven.api, parent: null]]\n"
                + "[ERROR] -> [Help 1]\n";
        scanResult(StepTestSupport.failed(1, out, "[INFO] Scanning for projects..."));

        StepExecutionResult r = executor.execute("code_scan", StepTestSupport.params("componentId", "5", "scanCommand", MVN), context);

        String msg = r.getErrorMessage();
        assertTrue(msg.contains("UnsupportedClassVersionError"), msg);
        assertTrue(msg.contains("class file version 55.0"), msg);
        assertFalse(msg.contains("-----"), msg);
        assertFalse(msg.contains("realm ="), msg);
        assertFalse(msg.contains("urls[0]"), msg);
        assertTrue(msg.contains("JDK 11"), "提示构建节点 JDK 版本: " + msg);
    }

    @Test
    void withoutErrorLinesLastLineIsUsed() {
        scanResult(StepTestSupport.failed(127, "INFO starting\nsh: sonar-scanner: command not found\n\n", "INFO starting"));

        StepExecutionResult r = executor.execute("code_scan", StepTestSupport.params("componentId", "5", "scanCommand", MVN), context);

        assertTrue(r.getErrorMessage().contains("sonar-scanner: command not found"), r.getErrorMessage());
        assertFalse(r.getErrorMessage().contains("INFO starting"), r.getErrorMessage());
    }

    /** 联调问题 L2：无需认证的组件扫描被拒时，提示要允许匿名执行分析或配 Token */
    @Test
    void anonymousNotAuthorizedGivesHint() {
        sonar("http://sonar.local", "none", null, null);
        scanResult(StepTestSupport.failed(2, "INFO a\nERROR Not authorized. Please check the properties sonar.login and sonar.password.\n", "INFO a"));

        StepExecutionResult r = executor.execute("code_scan", StepTestSupport.params("componentId", "5", "scanCommand", MVN), context);

        assertTrue(r.getErrorMessage().contains("Not authorized"), r.getErrorMessage());
        assertTrue(r.getErrorMessage().contains("Anyone") && r.getErrorMessage().contains("执行分析"), r.getErrorMessage());
    }

    @Test
    void notWaitingForGateIsNone() {
        scanResult(StepTestSupport.ok("ANALYSIS SUCCESSFUL"));

        StepExecutionResult r = executor.execute("code_scan", StepTestSupport.params(
                "componentId", "5", "scanCommand", MVN, "waitQualityGate", "false"), context);

        assertTrue(r.getSuccess(), r.getErrorMessage());
        assertFalse(sentCommand().contains("qualitygate.wait"));
        assertEquals("NONE", r.getReportData().get("report.gate"));
    }

    @Test
    void userWrittenWaitFlagIsKept() {
        scanResult(StepTestSupport.ok("QUALITY GATE STATUS: PASSED"));

        executor.execute("code_scan", StepTestSupport.params("componentId", "5",
                "scanCommand", "sonar-scanner -Dsonar.qualitygate.wait=true -Dsonar.qualitygate.timeout=600"), context);

        String cmd = sentCommand();
        assertEquals(1, StepTestSupport.count(cmd, "sonar.qualitygate.wait"), cmd);
    }

    @Test
    void apiKeyAndPasswordAlsoWork() {
        sonar("https://sonar.example.com", "username_password", "password", "pw-token-xyz");
        scanResult(StepTestSupport.ok("QUALITY GATE STATUS: PASSED"));

        StepExecutionResult r = executor.execute("code_scan", StepTestSupport.params("componentId", "5", "scanCommand", MVN), context);

        assertTrue(r.getSuccess(), r.getErrorMessage());
        assertTrue(sentCommand().contains("\npw-token-xyz\n"), "Token 只出现在 heredoc 正文里");
    }

    @Test
    void anonymousSonarRunsWithoutToken() {
        sonar("http://sonar.local", "none", null, null);
        scanResult(StepTestSupport.ok("QUALITY GATE STATUS: PASSED"));

        StepExecutionResult r = executor.execute("code_scan", StepTestSupport.params("componentId", "5", "scanCommand", MVN), context);

        assertTrue(r.getSuccess(), r.getErrorMessage());
        assertFalse(sentCommand().contains("SONAR_TOKEN"));
    }

    @Test
    void dashboardUrlMustBeHttp() {
        when(node.captureOnBuildNode(any(PipelineExecutionContext.class), contains("report-task.txt"), anyString()))
                .thenReturn(StepTestSupport.ok("projectKey=a\ndashboardUrl=javascript:alert(1)\n"));
        scanResult(StepTestSupport.ok("QUALITY GATE STATUS: PASSED"));

        StepExecutionResult r = executor.execute("code_scan", StepTestSupport.params("componentId", "5", "scanCommand", MVN), context);

        assertNull(r.getReportData().get("report.dashboardUrl"));
    }

    @Test
    void componentProblemsFailBeforeRunning() {
        assertFalse(executor.execute("code_scan", StepTestSupport.params("scanCommand", MVN), context).getSuccess());
        assertFalse(executor.execute("code_scan", StepTestSupport.params("componentId", "5"), context).getSuccess());
        assertFalse(executor.execute("code_scan", StepTestSupport.params("componentId", "abc", "scanCommand", MVN), context).getSuccess());
        StepExecutionResult missing = executor.execute("code_scan", StepTestSupport.params("componentId", "9", "scanCommand", MVN), context);
        assertTrue(missing.getErrorMessage().contains("不存在"), missing.getErrorMessage());

        Component git = new Component();
        git.setId(6L);
        git.setType("gitlab");
        git.setStatus(1);
        git.setUrl("https://gitlab.example.com");
        when(componentMapper.selectById(6L)).thenReturn(git);
        StepExecutionResult wrongType = executor.execute("code_scan", StepTestSupport.params("componentId", "6", "scanCommand", MVN), context);
        assertTrue(wrongType.getErrorMessage().contains("不是 SonarQube"), wrongType.getErrorMessage());

        Component disabled = new Component();
        disabled.setId(7L);
        disabled.setType("sonarqube");
        disabled.setStatus(0);
        disabled.setUrl("http://sonar");
        when(componentMapper.selectById(7L)).thenReturn(disabled);
        StepExecutionResult off = executor.execute("code_scan", StepTestSupport.params("componentId", "7", "scanCommand", MVN), context);
        assertTrue(off.getErrorMessage().contains("已禁用"), off.getErrorMessage());

        verify(node, never()).runOnBuildNode(any(PipelineExecutionContext.class), anyString(), anyString(), anyCollection());
    }

    @Test
    void tokenPrintedByScannerIsMaskedInError() {
        when(node.runOnBuildNode(any(PipelineExecutionContext.class), anyString(), anyString(), anyCollection()))
                .thenReturn(StepTestSupport.failed(1, "token=***", "bad token ***"));

        StepExecutionResult r = executor.execute("code_scan", StepTestSupport.params("componentId", "5", "scanCommand", MVN), context);

        assertFalse(r.getErrorMessage().contains(TOKEN));
        assertFalse(Collections.singletonList(r.getReportData()).toString().contains(TOKEN));
    }
}
