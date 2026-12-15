package com.opsflow.integration.pipeline;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.api.dto.TemplateVariableCheckDTO;
import com.opsflow.integration.pipeline.step.impl.DockerBuildStepExecutor;
import com.opsflow.integration.pipeline.step.impl.PushImageStepExecutor;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 步骤命令（构建命令、docker build / push 命令、额外部署脚本、清理命令）里的 ${变量} 检查。
 * 变量清单以执行器实际替换的为准，见 {@link StepCommandVariables}。
 */
class StepCommandVariableCheckTest {

    private static final String BUILD = StepCommandVariables.TYPE_BUILD_COMMAND;
    private static final String DOCKER_BUILD = StepCommandVariables.TYPE_DOCKER_BUILD_COMMAND;
    private static final String DOCKER_PUSH = StepCommandVariables.TYPE_DOCKER_PUSH_COMMAND;
    private static final String DEPLOY_SCRIPT = StepCommandVariables.TYPE_DEPLOY_SCRIPT;
    private static final String CLEAN = StepCommandVariables.TYPE_CLEAN_COMMAND;

    private static TemplateVariableCheckDTO.Issue issue(TemplateVariableCheckDTO result, String placeholder) {
        return result.getIssues().stream()
                .filter(i -> placeholder.equals(i.getPlaceholder()))
                .findFirst()
                .orElse(null);
    }

    private static Set<String> names(List<TemplateVariableCheckDTO.Variable> variables) {
        return variables.stream().map(TemplateVariableCheckDTO.Variable::getName).collect(Collectors.toSet());
    }

    private static Set<String> usedNames(TemplateVariableCheckDTO result) {
        return result.getUsed().stream().map(TemplateVariableCheckDTO.UsedVariable::getName).collect(Collectors.toSet());
    }

    @Test
    void buildCommandAcceptsPlatformVariables() {
        TemplateVariableCheckDTO result = PipelineTemplateVariableChecker.check(BUILD,
                "npm ci && npm run build:${env}\necho ${branch} ${commitId} ${serviceName}");

        assertTrue(result.isPassed(), "构建命令里的平台变量应通过: " + result.getIssues());
        assertEquals(Set.of("env", "branch", "commitId", "serviceName"), usedNames(result));
        assertEquals(BUILD, result.getType());
    }

    @Test
    void buildCommandReportsTypoWithSuggestion() {
        TemplateVariableCheckDTO result = PipelineTemplateVariableChecker.check(BUILD, "npm run build:${evn}");

        assertFalse(result.isPassed());
        TemplateVariableCheckDTO.Issue issue = issue(result, "${evn}");
        assertNotNull(issue);
        assertEquals("env", issue.getSuggestion());
        assertTrue(issue.getMessage().contains("shell"), "命令里的未知变量要说明会交给 shell: " + issue.getMessage());
    }

    @Test
    void shellVariablesInCommandsAreNotErrors() {
        String command = "set -e; JAR=$(find . -name '*.jar' | head -1); cp \"$JAR\" target/app.jar; "
                + "echo ${JAVA_HOME} ${1} ${JAR:-none} $HOME";
        TemplateVariableCheckDTO result = PipelineTemplateVariableChecker.check(BUILD, command);

        assertTrue(result.isPassed(), "shell 变量不应报错: " + result.getIssues());
        assertTrue(result.getPassthrough().containsAll(Arrays.asList("${JAVA_HOME}", "${1}", "${JAR:-none}", "$JAR", "$HOME")),
                "shell 变量应列为原样保留: " + result.getPassthrough());
        assertTrue(result.getPassthrough().stream().anyMatch(p -> p.startsWith("$(find")),
                "命令替换应列为原样保留: " + result.getPassthrough());
    }

    @Test
    void shellStyleReferenceToPlatformVariableExplainsItIsNotReplaced() {
        TemplateVariableCheckDTO result = PipelineTemplateVariableChecker.check(BUILD, "npm run build:$env");

        TemplateVariableCheckDTO.Issue issue = issue(result, "$env");
        assertNotNull(issue, "命令里把平台变量写成 $env 应提示: " + result.getIssues());
        assertEquals("env", issue.getSuggestion());
        assertTrue(issue.getMessage().contains("shell"), issue.getMessage());
    }

    @Test
    void dockerBuildCommandOnlyKnowsItsOwnVariables() {
        TemplateVariableCheckDTO result = PipelineTemplateVariableChecker.check(DOCKER_BUILD,
                "docker build --build-arg ENV=${env} -f ${dockerfilePath} -t ${registry}/${namespace}/${serviceName}:${tag} ${workspace}");

        assertEquals(Set.of("dockerfilePath", "registry", "namespace", "serviceName", "tag", "workspace"), usedNames(result));
        TemplateVariableCheckDTO.Issue env = issue(result, "${env}");
        assertNotNull(env, "docker build 命令不替换 ${env}，应提示");
        assertTrue(env.getMessage().contains("构建命令"), "应说明它在哪里可用: " + env.getMessage());
    }

    @Test
    void dockerPushCommandKnowsOnlyImage() {
        assertTrue(PipelineTemplateVariableChecker.check(DOCKER_PUSH, "docker push ${image}").isPassed());
        TemplateVariableCheckDTO result = PipelineTemplateVariableChecker.check(DOCKER_PUSH, "docker push ${imageTag}");
        assertNotNull(issue(result, "${imageTag}"));
    }

    @Test
    void deployScriptAndCleanCommandReplaceNoPlatformVariables() {
        for (String type : Arrays.asList(DEPLOY_SCRIPT, CLEAN)) {
            assertTrue(StepCommandVariables.supportedVariables(type).isEmpty(), type);
            TemplateVariableCheckDTO result = PipelineTemplateVariableChecker.check(type,
                    "kubectl -n ${namespace} rollout restart deploy/${serviceName}; echo ${KUBECONFIG} $HOME");

            assertNotNull(issue(result, "${namespace}"), type + " 不替换平台变量，应提示: " + result.getIssues());
            assertNotNull(issue(result, "${serviceName}"), type);
            assertNull(issue(result, "${KUBECONFIG}"), type);
            assertTrue(result.getPassthrough().contains("$HOME"), type);
        }
    }

    @Test
    void templateCheckIsUnchangedByCommandRules() {
        // Deployment 模版里的 $HOME 不属于命令，不应新增原样保留项
        TemplateVariableCheckDTO result = PipelineTemplateVariableChecker.check("deployment", "value: $HOME");
        assertTrue(result.getPassthrough().isEmpty(), result.getPassthrough().toString());
        // ${baseImage} 的 FROM 提示只针对模版
        TemplateVariableCheckDTO command = PipelineTemplateVariableChecker.check(BUILD, "echo ${baseImage}");
        assertFalse(issue(command, "${baseImage}").getMessage().contains("FROM"));
    }

    @Test
    void serviceDisplayNameInBuildCommandWarnsAboutUnsafeValue() {
        TemplateVariableCheckDTO result = PipelineTemplateVariableChecker.check(BUILD, "echo ${service}");
        assertTrue(result.isPassed());
        assertNotNull(result.getUsed().get(0).getCondition(), "${service} 可能含中文，构建会失败，应有前提说明");
    }

    /**
     * 构建命令的变量表就是 {@link PipelineTemplateRenderer#buildVariables} 加上下文参数：
     * 清单里的每个变量，在完整上下文下都要被 BuildStepExecutor 真正替换掉。
     */
    @Test
    void everyBuildCommandVariableIsReallyReplaced() {
        PipelineExecutionContext context = new PipelineExecutionContext();
        PipelineExecutionContext.ServiceInfo service = new PipelineExecutionContext.ServiceInfo();
        service.setName("order");
        service.setCode("order-service");
        service.setK8sDeployment("order-service");
        service.setBranch("main");
        service.setServicePort(8081);
        context.setService(service);
        PipelineExecutionContext.EnvironmentInfo env = new PipelineExecutionContext.EnvironmentInfo();
        env.setName("test");
        env.setK8sNamespace("test-ns");
        context.setEnvironment(env);
        Map<String, String> params = new HashMap<>();
        params.put("gitRepo", "https://git.local/a/order.git");
        params.put("branch", "main");
        params.put("gitType", "branch");
        params.put("envName", "test");
        params.put("k8sNamespace", "test-ns");
        context.setParameters(params);
        Map<String, String> stepParams = new HashMap<>(params);
        stepParams.put("imageFullName", "harbor.local/test/order-service:1.0");
        stepParams.put("imageTag", "1.0");
        stepParams.put("commitId", "abc123");

        Map<String, String> variables = PipelineTemplateRenderer.buildVariables(context, stepParams);
        for (String name : names(StepCommandVariables.supportedVariables(BUILD))) {
            assertTrue(variables.containsKey(name), "构建命令清单里的 ${" + name + "} 执行时不会被替换");
        }
    }

    @Test
    void defaultCommandsPass() {
        assertTrue(PipelineTemplateVariableChecker.check(DOCKER_BUILD, DockerBuildStepExecutor.DEFAULT_DOCKER_BUILD_COMMAND).isPassed());
        assertTrue(PipelineTemplateVariableChecker.check(DOCKER_PUSH, PushImageStepExecutor.DEFAULT_DOCKER_PUSH_COMMAND).isPassed());
    }

    /** 出厂步骤（V2）里的命令都要能通过检查，不能一打开编辑就被拦 */
    @Test
    void shippedStepCommandsPass() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        String lit = "'([^'\\\\]*+(?:\\\\.[^'\\\\]*+)*+)'";
        String v2 = readResource("/db/migration/V2__default_data.sql");
        Matcher rows = Pattern.compile("(?m)^INSERT INTO `pipeline_step_def` \\([^)]*\\) VALUES \\((\\d+),"
                + lit + "," + lit + "," + lit + "," + lit + "," + lit).matcher(v2);
        int checked = 0;
        while (rows.find()) {
            JsonNode config = mapper.readTree(unescapeMysqlString(rows.group(6)));
            checked += assertCommandsPass(rows.group(2), config);
        }
        assertTrue(checked >= 3, "出厂步骤里至少有构建命令和 docker build 命令，实际检查了 " + checked + " 条");
    }

    private static int assertCommandsPass(String stepName, JsonNode config) {
        int count = 0;
        for (Map.Entry<String, String> entry : StepCommandVariables.typesByField().entrySet()) {
            JsonNode value = config.get(entry.getKey());
            if (value != null && !value.asText().trim().isEmpty()) {
                count += assertCommandPasses(stepName, entry.getValue(), value.asText());
            }
        }
        return count;
    }

    private static int assertCommandPasses(String stepName, String type, String command) {
        TemplateVariableCheckDTO result = PipelineTemplateVariableChecker.check(type, command);
        assertTrue(result.getIssues().isEmpty(), "出厂步骤「" + stepName + "」的 " + type + " 有变量问题: "
                + result.getIssues().stream().map(i -> i.getPlaceholder() + " " + i.getMessage()).collect(Collectors.toList()));
        return 1;
    }

    private static String unescapeMysqlString(String literal) {
        return PipelineTemplateVariableCheckerTest.unescapeMysqlString(literal);
    }

    private static String readResource(String path) throws Exception {
        return PipelineTemplateVariableCheckerTest.readResource(path);
    }
}
