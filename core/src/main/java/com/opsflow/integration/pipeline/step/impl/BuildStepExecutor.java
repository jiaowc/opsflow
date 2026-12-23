package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.integration.pipeline.ArtifactCollector;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.PipelineNodeKind;
import com.opsflow.integration.pipeline.PipelineTemplateRenderer;
import com.opsflow.integration.pipeline.StageLogHelper;
import com.opsflow.integration.pipeline.step.StepExecutor;
import com.opsflow.integration.pipeline.step.StepExecutionResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 构建步骤执行器（支持Maven、Gradle等）。
 * <p>步骤内容设了 {@code collectArtifact}（如 {@code target/app.jar}）时，构建成功后再按服务的「构建产物」
 * 收集本服务的 jar 拷到该位置，规则见 {@link ArtifactCollector}；没设时只执行构建命令（老步骤行为不变）。</p>
 */
@Slf4j
@Component
public class BuildStepExecutor implements StepExecutor {

    /** 构建命令里的 ${变量名}；只认纯标识符，${VAR:-x}、${1} 等 shell 写法不匹配 */
    private static final Pattern COMMAND_PLACEHOLDER = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)\\}");
    /** 允许直接拼进 shell 命令的取值：不含空白、引号、$、;、| 等会改变命令结构的字符 */
    private static final Pattern SAFE_COMMAND_VALUE = Pattern.compile("[A-Za-z0-9._/:@+=,-]+");

    /** 步骤内容参数：收集产物到的位置，如 target/app.jar；不填不收集 */
    public static final String PARAM_COLLECT_ARTIFACT = "collectArtifact";

    @Autowired
    private NodeCommandHelper nodeCommandHelper;

    @Override
    public StepExecutionResult execute(String stepType, Map<String, String> stepParams, PipelineExecutionContext context) {
        StepExecutionResult result = new StepExecutionResult();
        result.setSuccess(false);
        result.setOutputData(new HashMap<>());

        try {
            String workspace = context.getWorkspace();
            String buildCommand = stepParams.getOrDefault("buildCommand", context.getService().getBuildCommand());

            if (buildCommand == null || buildCommand.isEmpty()) {
                buildCommand = "mvn clean package -DskipTests";
            }
            // 支持 ${env}、${branch} 等平台变量，如 npm run build:${env}
            buildCommand = renderBuildCommand(buildCommand, PipelineTemplateRenderer.buildVariables(context, stepParams));

            // 收集产物的参数在构建前校验，填错了不白跑一次构建
            String collectOutput = null;
            String artifactPath = null;
            String collectRaw = stepParams.get(PARAM_COLLECT_ARTIFACT);
            if (collectRaw != null && !collectRaw.trim().isEmpty()) {
                try {
                    collectOutput = ArtifactCollector.normalizeOutput(collectRaw);
                    artifactPath = ArtifactCollector.normalizeArtifactPath(
                        context.getService() != null ? context.getService().getArtifactPath() : null);
                } catch (IllegalArgumentException e) {
                    // 配置问题：不打堆栈，原因直接给用户
                    result.setErrorMessage(e.getMessage());
                    StageLogHelper.emitLine(context, "[错误] " + e.getMessage());
                    return result;
                }
            }

            String nodeDesc = nodeCommandHelper.describeBuildNode(context);
            StringBuilder logBuilder = StageLogHelper.start(context, "代码构建");
            StageLogHelper.appendKv(logBuilder, context, "执行节点", nodeDesc);
            StageLogHelper.appendKv(logBuilder, context, "工作目录", workspace);
            StageLogHelper.appendKv(logBuilder, context, "服务",
                context.getService() != null ? context.getService().getCode() : "-");
            if (context.getStepTimeoutSeconds() != null) {
                StageLogHelper.appendKv(logBuilder, context, "超时(秒)", String.valueOf(context.getStepTimeoutSeconds()));
            }
            StageLogHelper.appendCommand(logBuilder, context, buildCommand);
            StageLogHelper.appendSection(logBuilder, context, "命令输出");

            log.info("执行构建命令: {} 在目录: {} 节点: {}", buildCommand, workspace, nodeDesc);

            NodeCommandHelper.CommandResult cmdResult = nodeCommandHelper.runOnBuildNode(context, buildCommand, workspace);
            StageLogHelper.appendCommandResult(logBuilder, context, cmdResult);

            if (!cmdResult.isSuccess()) {
                result.setLog(StageLogHelper.finalLog(context, logBuilder));
                result.setErrorMessage(cmdResult.getErrorMessage() != null
                    ? cmdResult.getErrorMessage()
                    : "构建失败，退出码: " + cmdResult.getExitCode());
                return result;
            }

            if (collectOutput != null) {
                String error = collectArtifact(context, workspace, logBuilder, artifactPath, collectOutput);
                if (error != null) {
                    result.setLog(StageLogHelper.finalLog(context, logBuilder));
                    result.setErrorMessage(error);
                    return result;
                }
            }

            result.setLog(StageLogHelper.finalLog(context, logBuilder));
            result.setSuccess(true);
            log.info("构建成功");

        } catch (Exception e) {
            log.error("构建失败", e);
            result.setErrorMessage("构建失败: " + e.getMessage());
            StageLogHelper.emitLine(context, "[异常] " + e.getMessage());
        }

        return result;
    }

    /**
     * 在构建节点上收集本服务的 jar。
     *
     * @return 失败原因；成功返回 null
     */
    private String collectArtifact(PipelineExecutionContext context, String workspace, StringBuilder logBuilder,
                                   String artifactPath, String output) {
        StageLogHelper.appendSection(logBuilder, context, "收集产物");
        StageLogHelper.appendKv(logBuilder, context, "构建产物",
            artifactPath != null ? artifactPath : "未填写，自动选择");
        StageLogHelper.appendKv(logBuilder, context, "输出到", output);
        NodeCommandHelper.CommandResult collect = nodeCommandHelper.runOnBuildNode(
            context, ArtifactCollector.buildCommand(artifactPath, output), workspace);
        StageLogHelper.appendCommandResult(logBuilder, context, collect);
        if (collect.isSuccess()) {
            return null;
        }
        String reason = ArtifactCollector.extractError(collect.getOutput());
        return reason != null ? reason : "收集产物失败，退出码: " + collect.getExitCode();
    }

    @Override
    public Set<PipelineNodeKind> requiredNodeKinds() {
        return EnumSet.of(PipelineNodeKind.BUILD);
    }

    @Override
    public boolean supports(String stepType) {
        return "build".equalsIgnoreCase(stepType);
    }

    /**
     * 把构建命令里的 ${变量名} 替换成平台变量的值，变量表与 Dockerfile / K8s 模版一致
     * （见 {@link PipelineTemplateRenderer#buildVariables}）。
     * <p>
     * 平台不认识的变量名原样保留，交给构建节点的 shell 处理（如 ${JAVA_HOME}）。
     * 取值会直接拼进 shell 命令，因此只接受不含空白和 shell 特殊字符的值；
     * 分支名这类外部可控的值不合规时直接报错，不执行命令。
     * </p>
     *
     * @param command   原始构建命令
     * @param variables 平台变量表
     * @return 替换后的命令
     * @throws IllegalArgumentException 用到的变量取值含不允许的字符
     */
    static String renderBuildCommand(String command, Map<String, String> variables) {
        if (command == null || command.isEmpty() || variables == null || variables.isEmpty()) {
            return command;
        }
        Matcher matcher = COMMAND_PLACEHOLDER.matcher(command);
        StringBuffer rendered = new StringBuffer();
        while (matcher.find()) {
            String name = matcher.group(1);
            String value = variables.get(name);
            if (value == null) {
                matcher.appendReplacement(rendered, Matcher.quoteReplacement(matcher.group()));
                continue;
            }
            if (!SAFE_COMMAND_VALUE.matcher(value).matches()) {
                throw new IllegalArgumentException("构建命令中的变量 ${" + name + "} 取值为空或含有空格、引号等特殊字符，不能用于命令: " + value);
            }
            matcher.appendReplacement(rendered, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(rendered);
        return rendered.toString();
    }
}
