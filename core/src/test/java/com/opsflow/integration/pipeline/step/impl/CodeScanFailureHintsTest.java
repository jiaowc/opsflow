package com.opsflow.integration.pipeline.step.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.integration.credential.ComponentAuthResolver;
import com.opsflow.integration.credential.ResolvedAuth;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.step.StepExecutionResult;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 代码扫描失败时的排查方向（代码扫描实测 S3）：
 * <ul>
 *   <li>扫描命令失败时按输出归类，写进 report.reason（unreachable / unauthorized / scanner_missing / plugin_prefix / jdk），
 *       错误信息末尾附中文提示；归不了类的不写 reason；</li>
 *   <li>配了 Token 仍被拒时说明 sonar.login / sonar.password 是扫描器的旧参数名，平台用 SONAR_TOKEN 传 Token；</li>
 *   <li>门禁未通过时，在构建节点上用 curl 查本次的未通过条件，写进 report.gateConditions：项目 key 只取本次输出里
 *       门禁失败行的链接，<b>不用 report-task.txt</b>（工作目录里可能是上一次扫描留下的）；查回的状态不是 ERROR、
 *       没有 curl、输出里没有链接时跳过，步骤结果不变；Token 不出现在命令和结果里。</li>
 * </ul>
 */
class CodeScanFailureHintsTest {

    private static final String TOKEN = "squ_0123456789abcdef";
    private static final String MVN = "mvn -B verify sonar:sonar -Dsonar.host.url=${sonarHostUrl} -Dsonar.projectKey=${serviceName}";
    private static final String GATE_FAILED = "[ERROR] Failed to execute goal org.sonarsource.scanner.maven:sonar-maven-plugin:3.11.0.3922:sonar "
        + "(default-cli) on project ruoyi: QUALITY GATE STATUS: FAILED - View details on http://sonar.example.com:9000/dashboard?id=this-run-key -> [Help 1]";
    private static final String CONDITIONS_JSON = "{\"projectStatus\":{\"status\":\"ERROR\",\"conditions\":["
        + "{\"status\":\"ERROR\",\"metricKey\":\"code_smells\",\"comparator\":\"GT\",\"errorThreshold\":\"0\",\"actualValue\":\"517\"},"
        + "{\"status\":\"OK\",\"metricKey\":\"bugs\",\"comparator\":\"GT\",\"errorThreshold\":\"100\",\"actualValue\":\"32\"},"
        + "{\"status\":\"ERROR\",\"metricKey\":\"new_coverage\",\"comparator\":\"LT\",\"errorThreshold\":\"80\",\"actualValue\":\"12.5\"}]}}";
    private static final ObjectMapper MAPPER = new ObjectMapper();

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
        sonar(TOKEN);
        // 工作目录里是上一次扫描留下的 report-task.txt：项目 key 不同
        when(node.captureOnBuildNode(any(PipelineExecutionContext.class), contains("report-task.txt"), anyString()))
                .thenReturn(StepTestSupport.ok("projectKey=stale-key\nserverUrl=http://sonar.example.com:9000\n"
                        + "dashboardUrl=http://sonar.example.com:9000/dashboard?id=stale-key\nceTaskId=OLD\n"));
    }

    private void sonar(String token) {
        Component component = new Component();
        component.setId(5L);
        component.setType("sonarqube");
        component.setStatus(1);
        component.setUrl("http://sonar.example.com:9000");
        when(componentMapper.selectById(5L)).thenReturn(component);
        ResolvedAuth auth = new ResolvedAuth();
        auth.setAuthType(token != null ? "token" : "none");
        Map<String, String> config = new HashMap<>();
        if (token != null) {
            config.put("token", token);
        }
        auth.setAuthConfig(config);
        when(authResolver.resolve(component)).thenReturn(auth);
    }

    private StepExecutionResult scan(NodeCommandHelper.CommandResult result) {
        when(node.runOnBuildNode(any(PipelineExecutionContext.class), anyString(), anyString(), anyCollection()))
                .thenReturn(result);
        return executor.execute("code_scan", StepTestSupport.params("componentId", "5", "scanCommand", MVN), context);
    }

    private void conditionsReply(NodeCommandHelper.CommandResult reply) {
        when(node.captureOnBuildNode(any(PipelineExecutionContext.class), contains("api/qualitygates/project_status"), anyString()))
                .thenReturn(reply);
    }

    private String conditionsCommand() {
        ArgumentCaptor<String> cmd = ArgumentCaptor.forClass(String.class);
        verify(node, atLeastOnce()).captureOnBuildNode(any(PipelineExecutionContext.class), cmd.capture(), anyString());
        return cmd.getAllValues().stream().filter(c -> c.contains("api/qualitygates/project_status")).findFirst().orElse(null);
    }

    private static List<Map<String, String>> conditions(StepExecutionResult r) throws Exception {
        String json = r.getReportData().get("report.gateConditions");
        assertNotNull(json, "应有 report.gateConditions: " + r.getReportData());
        return MAPPER.readValue(json, new TypeReference<List<Map<String, String>>>() {});
    }

    // ---------- 失败原因分类 ----------

    @Test
    void unreachableSonarQube() {
        StepExecutionResult r = scan(StepTestSupport.failed(1,
            "[ERROR] Failed to execute goal ... SonarQube server [http://sonar.example.com:9000] can not be reached -> [Help 1]", null));
        assertFalse(r.getSuccess());
        assertEquals("unreachable", r.getReportData().get("report.reason"));
        assertTrue(r.getErrorMessage().contains("构建节点连不上 SonarQube"), r.getErrorMessage());
        assertTrue(r.getErrorMessage().contains("http://sonar.example.com:9000"), r.getErrorMessage());
    }

    @Test
    void connectionRefusedIsUnreachable() {
        StepExecutionResult r = scan(StepTestSupport.failed(1,
            "ERROR: Error during SonarScanner execution\nERROR: Failed to query server version: Connection refused", null));
        assertEquals("unreachable", r.getReportData().get("report.reason"));
    }

    @Test
    void rejectedTokenExplainsLegacyParameterNames() {
        StepExecutionResult r = scan(StepTestSupport.failed(1,
            "[ERROR] Failed to execute goal org.sonarsource.scanner.maven:sonar-maven-plugin:3.11.0.3922:sonar (default-cli) on project ruoyi: "
                + "Not authorized. Please check the properties sonar.login and sonar.password. -> [Help 1]", null));
        assertEquals("unauthorized", r.getReportData().get("report.reason"));
        String msg = r.getErrorMessage();
        assertTrue(msg.contains("Token 无效、已过期，或这个账号没有「执行分析」权限"), msg);
        assertTrue(msg.contains("旧参数名") && msg.contains("SONAR_TOKEN"), msg);
        assertFalse(msg.contains(TOKEN));
    }

    @Test
    void anonymousRejectionKeepsAnyoneHint() {
        sonar(null);
        StepExecutionResult r = scan(StepTestSupport.failed(1, "[ERROR] ... Not authorized. Please check the properties sonar.login and sonar.password.", null));
        assertEquals("unauthorized", r.getReportData().get("report.reason"));
        assertTrue(r.getErrorMessage().contains("Anyone"), r.getErrorMessage());
    }

    @Test
    void scannerNotInstalled() {
        StepExecutionResult r = scan(StepTestSupport.failed(127, "bash: line 1: sonar-scanner: command not found", null));
        assertEquals("scanner_missing", r.getReportData().get("report.reason"));
        assertTrue(r.getErrorMessage().contains("构建节点没有安装 sonar-scanner"), r.getErrorMessage());
    }

    @Test
    void mavenPluginPrefix() {
        StepExecutionResult r = scan(StepTestSupport.failed(1,
            "[ERROR] No plugin found for prefix 'sonar' in the current project and in the plugin groups", null));
        assertEquals("plugin_prefix", r.getReportData().get("report.reason"));
        assertTrue(r.getErrorMessage().contains("sonar-maven-plugin"), r.getErrorMessage());
    }

    @Test
    void jdkTooOld() {
        StepExecutionResult r = scan(StepTestSupport.failed(1,
            "[ERROR] ... java.lang.UnsupportedClassVersionError: org/sonarsource/scanner/maven/SonarQubeMojo has been compiled by a more recent version", null));
        assertEquals("jdk", r.getReportData().get("report.reason"));
    }

    @Test
    void unclassifiedFailureHasNoReason() {
        StepExecutionResult r = scan(StepTestSupport.failed(1, "[ERROR] COMPILATION ERROR : cannot find symbol", null));
        assertFalse(r.getSuccess());
        assertNull(r.getReportData().get("report.reason"));
    }

    @Test
    void successHasNoReasonAndNoConditionQuery() {
        StepExecutionResult r = scan(StepTestSupport.ok("[INFO] QUALITY GATE STATUS: PASSED - View details on http://sonar.example.com:9000/dashboard?id=this-run-key"));
        assertTrue(r.getSuccess());
        assertNull(r.getReportData().get("report.reason"));
        assertNull(r.getReportData().get("report.gateConditions"));
        verify(node, never()).captureOnBuildNode(any(PipelineExecutionContext.class), contains("project_status"), anyString());
    }

    // ---------- 门禁未通过的条件 ----------

    @Test
    void failedGateListsThisRunsFailedConditions() throws Exception {
        conditionsReply(StepTestSupport.ok("__OPSFLOW_GATE_BEGIN__\n" + CONDITIONS_JSON + "\n__OPSFLOW_GATE_END__\n"));

        StepExecutionResult r = scan(StepTestSupport.failed(1, GATE_FAILED, "QUALITY GATE STATUS: FAILED"));

        assertFalse(r.getSuccess());
        String cmd = conditionsCommand();
        assertNotNull(cmd, "门禁未通过时应在构建节点上查条件");
        assertTrue(cmd.contains("http://sonar.example.com:9000/api/qualitygates/project_status?projectKey=this-run-key"), cmd);
        assertFalse(cmd.contains("stale-key"), "不能用工作目录里旧的 report-task.txt: " + cmd);
        // Token 按 ShellSecrets 的写法经 600 临时文件进环境变量（同扫描命令），curl 那段只引用 $SONAR_TOKEN，参数里没有 Token
        String curlPart = cmd.substring(cmd.indexOf("command -v curl"));
        assertFalse(curlPart.contains(TOKEN), "curl 参数里不能有 Token: " + curlPart);
        assertTrue(curlPart.contains("\"$SONAR_TOKEN\" | curl -sS -m 10 -K - "), curlPart);

        List<Map<String, String>> list = conditions(r);
        assertEquals(2, list.size(), "只列未通过的条件: " + list);
        assertEquals("code_smells", list.get(0).get("metric"));
        assertEquals("GT", list.get(0).get("comparator"));
        assertEquals("0", list.get(0).get("threshold"));
        assertEquals("517", list.get(0).get("actual"));
        assertEquals("new_coverage", list.get(1).get("metric"));
        assertEquals("ERROR", r.getReportData().get("report.gate"));
        assertTrue(r.getErrorMessage().contains("code_smells"), r.getErrorMessage());
        assertFalse(r.getReportData().toString().contains(TOKEN));
    }

    @Test
    void conditionsSkippedWhenServerStatusIsNotError() {
        conditionsReply(StepTestSupport.ok("__OPSFLOW_GATE_BEGIN__\n{\"projectStatus\":{\"status\":\"OK\",\"conditions\":[]}}\n__OPSFLOW_GATE_END__\n"));
        StepExecutionResult r = scan(StepTestSupport.failed(1, GATE_FAILED, "QUALITY GATE STATUS: FAILED"));
        assertNull(r.getReportData().get("report.gateConditions"));
        assertTrue(r.getErrorMessage().contains("质量门禁未通过"), r.getErrorMessage());
    }

    @Test
    void conditionsSkippedWhenCurlMissingOrFails() {
        conditionsReply(StepTestSupport.ok("__OPSFLOW_GATE_NOCURL__\n"));
        StepExecutionResult r = scan(StepTestSupport.failed(1, GATE_FAILED, "QUALITY GATE STATUS: FAILED"));
        assertNull(r.getReportData().get("report.gateConditions"));
        assertTrue(r.getErrorMessage().contains("质量门禁未通过"), r.getErrorMessage());
        assertTrue(String.valueOf(r.getLog()).contains("未取到门禁条件"), String.valueOf(r.getLog()));
    }

    @Test
    void noConditionQueryWithoutThisRunsLink() {
        StepExecutionResult r = scan(StepTestSupport.failed(1, "[ERROR] QUALITY GATE STATUS: FAILED", "QUALITY GATE STATUS: FAILED"));
        assertEquals("ERROR", r.getReportData().get("report.gate"));
        assertNull(r.getReportData().get("report.gateConditions"));
        verify(node, never()).captureOnBuildNode(any(PipelineExecutionContext.class), contains("project_status"), anyString());
    }

    @Test
    void unsafeProjectKeyIsNotQueried() {
        StepExecutionResult r = scan(StepTestSupport.failed(1,
            "QUALITY GATE STATUS: FAILED - View details on http://sonar.example.com:9000/dashboard?id=a';rm${IFS}-rf${IFS}x", "x"));
        assertNull(r.getReportData().get("report.gateConditions"));
        verify(node, never()).captureOnBuildNode(any(PipelineExecutionContext.class), contains("project_status"), anyString());
    }

    @Test
    void tokenEchoedByServerIsMasked() throws Exception {
        conditionsReply(StepTestSupport.ok("__OPSFLOW_GATE_BEGIN__\n" + CONDITIONS_JSON.replace("517", TOKEN) + "\n__OPSFLOW_GATE_END__\n"));
        StepExecutionResult r = scan(StepTestSupport.failed(1, GATE_FAILED, "QUALITY GATE STATUS: FAILED"));
        assertFalse(r.getReportData().toString().contains(TOKEN));
        assertFalse(r.getErrorMessage().contains(TOKEN));
        assertEquals("***", conditions(r).get(0).get("actual"));
    }
}
