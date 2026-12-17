package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.integration.credential.ComponentAuthResolver;
import com.opsflow.integration.credential.ResolvedAuth;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.PipelineNodeKind;
import com.opsflow.integration.pipeline.PipelineTemplateRenderer;
import com.opsflow.integration.pipeline.ShellSecrets;
import com.opsflow.integration.pipeline.StageLogHelper;
import com.opsflow.integration.pipeline.step.StepExecutionResult;
import com.opsflow.integration.pipeline.step.StepExecutor;
import com.opsflow.integration.sonar.SonarQubeAuth;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 代码扫描步骤（type=code_scan，只放在 CI 阶段）：在构建节点的工作目录里执行扫描命令，把结果上传到 SonarQube。
 * <ul>
 *   <li>扫描命令里的 {@code ${sonarHostUrl}} 换成 SonarQube 组件的地址，其他平台变量同构建命令；</li>
 *   <li>Token 取自组件（或关联的凭据）的 token / apiKey / password，经 600 临时文件读进环境变量 SONAR_TOKEN，
 *       命令回显、阶段日志、错误信息、阶段结果里都不出现；组件选了「无需认证」就不传；</li>
 *   <li>等待质量门禁（默认开）时自动追加 {@code -Dsonar.qualitygate.wait=true}，门禁不通过扫描器会以非 0 退出，步骤失败；</li>
 *   <li>门禁结果从输出里的 {@code QUALITY GATE STATUS: PASSED|FAILED} 取，项目和链接从 report-task.txt 取；</li>
 *   <li>回滚时跳过本步骤（见 NativePipelineExecutor.rollbackSkipReason）。</li>
 * </ul>
 */
@Slf4j
@org.springframework.stereotype.Component
public class CodeScanStepExecutor implements StepExecutor {

    public static final String TYPE = "code_scan";
    static final String TOKEN_ENV = "SONAR_TOKEN";
    static final String WAIT_FLAG = "sonar.qualitygate.wait";

    static final String GATE_OK = "OK";
    static final String GATE_ERROR = "ERROR";
    static final String GATE_NONE = "NONE";
    static final String GATE_UNKNOWN = "UNKNOWN";

    private static final Pattern GATE_STATUS = Pattern.compile("QUALITY GATE STATUS:\\s*(PASSED|FAILED)");
    private static final Pattern VIEW_DETAILS = Pattern.compile("View details on (https?://\\S+)");
    /** Maven 插件、Gradle 插件、sonar-scanner 写 report-task.txt 的位置，取第一个存在的 */
    static final List<String> REPORT_TASK_FILES = List.of(
        "target/sonar/report-task.txt", "build/sonar/report-task.txt", ".scannerwork/report-task.txt");

    @Autowired
    private NodeCommandHelper nodeCommandHelper;

    @Autowired
    private ComponentMapper componentMapper;

    @Autowired
    private ComponentAuthResolver componentAuthResolver;

    @Override
    public StepExecutionResult execute(String stepType, Map<String, String> stepParams, PipelineExecutionContext context) {
        StepExecutionResult result = new StepExecutionResult();
        result.setSuccess(false);
        result.setOutputData(new HashMap<>());
        String token = null;
        try {
            // ---- 配置和组件校验 ----
            String rawCommand = stepParams.get("scanCommand");
            String componentIdRaw = stepParams.get("componentId");
            if (componentIdRaw == null || componentIdRaw.trim().isEmpty()) {
                return configError(result, context, "SonarQube 组件不能为空");
            }
            if (rawCommand == null || rawCommand.trim().isEmpty()) {
                return configError(result, context, "扫描命令不能为空");
            }
            Long componentId;
            try {
                componentId = Long.valueOf(componentIdRaw.trim());
            } catch (NumberFormatException e) {
                return configError(result, context, "SonarQube 组件 ID 不正确: " + componentIdRaw);
            }
            Component component = componentMapper.selectById(componentId);
            if (component == null) {
                return configError(result, context, "SonarQube 组件（ID " + componentId + "）不存在，请在步骤里重新选择");
            }
            if (!SonarQubeAuth.COMPONENT_TYPE.equalsIgnoreCase(trim(component.getType()))) {
                return configError(result, context, "组件「" + component.getName() + "」不是 SonarQube 组件");
            }
            if (component.getStatus() == null || component.getStatus() != 1) {
                return configError(result, context, "SonarQube 组件「" + component.getName() + "」已禁用");
            }
            String hostUrl = SonarQubeAuth.normalizeHostUrl(component.getUrl());
            if (hostUrl == null) {
                return configError(result, context, "SonarQube 组件「" + component.getName() + "」的地址必须以 http:// 或 https:// 开头");
            }
            ResolvedAuth auth = componentAuthResolver.resolve(component);
            token = auth != null && auth.hasAuth() ? SonarQubeAuth.resolveToken(auth.getAuthType(), auth.getAuthConfig()) : null;

            boolean waitGate = !"false".equalsIgnoreCase(trim(stepParams.get("waitQualityGate")));
            String scanCommand;
            try {
                Map<String, String> variables = new HashMap<>(PipelineTemplateRenderer.buildVariables(context, stepParams));
                variables.put("sonarHostUrl", hostUrl);
                scanCommand = BuildStepExecutor.renderBuildCommand(rawCommand.trim(), variables);
            } catch (IllegalArgumentException e) {
                return configError(result, context, e.getMessage());
            }
            if (waitGate && !scanCommand.contains(WAIT_FLAG)) {
                scanCommand = scanCommand + " -D" + WAIT_FLAG + "=true";
            }

            String workspace = context.getWorkspace();
            String nodeDesc = nodeCommandHelper.describeBuildNode(context);
            StringBuilder logBuilder = StageLogHelper.start(context, "代码扫描");
            StageLogHelper.appendKv(logBuilder, context, "执行节点", nodeDesc);
            StageLogHelper.appendKv(logBuilder, context, "工作目录", workspace);
            StageLogHelper.appendKv(logBuilder, context, "SonarQube", hostUrl + "（组件「" + component.getName() + "」）");
            StageLogHelper.appendKv(logBuilder, context, "Token", token != null
                ? "已通过环境变量 " + TOKEN_ENV + " 传入"
                : "组件未配置 Token，按匿名访问");
            StageLogHelper.appendKv(logBuilder, context, "质量门禁", waitGate ? "等待结果，不通过则流水线失败" : "不等待，只上传扫描结果");
            if (context.getStepTimeoutSeconds() != null) {
                StageLogHelper.appendKv(logBuilder, context, "超时(秒)", String.valueOf(context.getStepTimeoutSeconds()));
            }
            StageLogHelper.appendCommand(logBuilder, context, scanCommand);
            StageLogHelper.appendSection(logBuilder, context, "命令输出");

            Set<String> secrets = token != null ? Collections.singleton(token) : Collections.emptySet();
            String fullCommand = (token != null ? ShellSecrets.exportSecretEnv(TOKEN_ENV, token) : "") + scanCommand;
            log.info("执行代码扫描: {} 在目录: {} 节点: {}", scanCommand, workspace, nodeDesc);
            NodeCommandHelper.CommandResult run = nodeCommandHelper.runOnBuildNode(context, fullCommand, workspace, secrets);
            StageLogHelper.appendCommandResult(logBuilder, context, run);

            // ---- 结果 ----
            String output = ShellSecrets.mask(run.getOutput(), secrets);
            String gate = gateOf(output, waitGate);
            Map<String, String> task = readReportTask(context, workspace, secrets);
            String dashboardUrl = httpOnly(task.get("dashboardUrl"));
            if (dashboardUrl == null) {
                dashboardUrl = httpOnly(lastMatch(VIEW_DETAILS, output));
            }
            Map<String, String> report = new LinkedHashMap<>();
            report.put("report.kind", "code_scan");
            report.put("report.gate", gate);
            putIfPresent(report, "report.projectKey", task.get("projectKey"));
            putIfPresent(report, "report.dashboardUrl", dashboardUrl);
            result.setReportData(report);
            StageLogHelper.appendKv(logBuilder, context, "质量门禁结果", gateLabel(gate));
            if (dashboardUrl != null) {
                StageLogHelper.appendKv(logBuilder, context, "查看结果", dashboardUrl);
            }

            if (GATE_ERROR.equals(gate)) {
                return fail(result, context, logBuilder, "质量门禁未通过"
                    + (dashboardUrl != null ? "，详情见 " + dashboardUrl : ""));
            }
            if (!run.isSuccess()) {
                String reason = failureSummary(output);
                if (reason == null) {
                    reason = ShellSecrets.mask(run.getErrorMessage(), secrets);
                }
                String hint = token == null && containsIgnoreCase(output, "not authorized")
                    ? "。组件为无需认证：SonarQube 要给 Anyone 开全局「执行分析」权限，或给组件配 Token"
                    : "";
                if (containsIgnoreCase(output, "unsupportedclassversionerror") || containsIgnoreCase(output, "class file version")) {
                    hint += "。构建节点的 JDK 版本太低：sonar-maven-plugin 3.11 需要 JDK 11 及以上，可在扫描命令前切换 JAVA_HOME";
                }
                return fail(result, context, logBuilder, "代码扫描失败，退出码 " + run.getExitCode()
                    + (reason != null ? ": " + reason : "") + hint);
            }
            result.setLog(StageLogHelper.finalLog(context, logBuilder));
            result.setSuccess(true);
        } catch (Exception e) {
            log.error("代码扫描步骤执行异常", e);
            String message = token != null
                ? ShellSecrets.mask(e.getMessage(), Collections.singleton(token))
                : e.getMessage();
            result.setErrorMessage("代码扫描步骤执行异常: " + message);
            StageLogHelper.emitLine(context, "[异常] " + message);
        }
        return result;
    }

    /** 失败摘要最多取几条 ERROR 行、每条最多多少字符 */
    private static final int SUMMARY_MAX_LINES = 2;
    private static final int SUMMARY_LINE_MAX_CHARS = 300;
    private static final Pattern ERROR_LINE = Pattern.compile("(^|\\s|\\[)ERROR(\\]|:|\\s|$)");
    /** Maven 的帮助行和类加载信息、扫描器的固定提示行：不是失败原因（按去掉 ERROR 前缀后的开头匹配，小写） */
    private static final List<String> BOILERPLATE = List.of(
        "to see the full stack trace", "re-run ", "for more information about the errors",
        "[help ", "-> [help", "error during sonarscanner", "error during sonar runner",
        "realm =", "strategy =", "urls[", "number of foreign imports", "import:");
    /** 只有 - = _ * 的分隔线 */
    private static final Pattern SEPARATOR = Pattern.compile("[-=_*\\s]{3,}");
    /** 超长行里的 Java 异常名（如 java.lang.UnsupportedClassVersionError:），从这里开始截能露出原因 */
    private static final Pattern EXCEPTION_NAME = Pattern.compile("([A-Za-z_$][\\w$]*\\.)*[A-Za-z_$][\\w$]*(Error|Exception):");

    /**
     * 从扫描输出里挑出失败原因（卡片上显示的摘要）：优先取 ERROR 行（去掉空行、Maven 帮助行和扫描器固定提示行），
     * 最多 {@value #SUMMARY_MAX_LINES} 条；没有 ERROR 行取最后一行非空输出；没有输出返回 null。
     */
    static String failureSummary(String output) {
        if (output == null || output.trim().isEmpty()) {
            return null;
        }
        String[] lines = output.split("\\r?\\n");
        List<String> errors = new java.util.ArrayList<>();
        String lastNonEmpty = null;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            lastNonEmpty = line;
            if (!ERROR_LINE.matcher(line).find()) {
                continue;
            }
            String body = line.replaceFirst("^.*?\\bERROR\\]?:?\\s*", "").trim();
            String lower = body.toLowerCase();
            if (body.isEmpty() || SEPARATOR.matcher(body).matches() || BOILERPLATE.stream().anyMatch(lower::startsWith)) {
                continue;
            }
            if (!errors.contains(line) && errors.size() < SUMMARY_MAX_LINES) {
                errors.add(cutLine(line));
            }
        }
        if (!errors.isEmpty()) {
            return String.join("；", errors);
        }
        return lastNonEmpty != null ? cutLine(lastNonEmpty) : null;
    }

    /**
     * 每行最多 {@value #SUMMARY_LINE_MAX_CHARS} 个字符。超长行里有 Java 异常名时从最后一个异常名开始截
     * （Maven 的 Failed to execute goal 行前半段都是插件坐标，原因在后面），否则取开头。
     */
    static String cutLine(String line) {
        if (line.length() <= SUMMARY_LINE_MAX_CHARS) {
            return line;
        }
        Matcher m = EXCEPTION_NAME.matcher(line);
        int start = -1;
        while (m.find()) {
            start = m.start();
        }
        if (start > 0) {
            String tail = line.substring(start);
            return "…" + (tail.length() <= SUMMARY_LINE_MAX_CHARS ? tail : tail.substring(0, SUMMARY_LINE_MAX_CHARS) + "…");
        }
        return line.substring(0, SUMMARY_LINE_MAX_CHARS) + "…";
    }

    private static boolean containsIgnoreCase(String text, String part) {
        return text != null && text.toLowerCase().contains(part);
    }

    static String gateOf(String output, boolean waitGate) {
        String status = lastMatch(GATE_STATUS, output);
        if ("PASSED".equals(status)) {
            return GATE_OK;
        }
        if ("FAILED".equals(status)) {
            return GATE_ERROR;
        }
        return waitGate ? GATE_UNKNOWN : GATE_NONE;
    }

    private static String lastMatch(Pattern pattern, String text) {
        if (text == null) {
            return null;
        }
        Matcher m = pattern.matcher(text);
        String found = null;
        while (m.find()) {
            found = m.group(1);
        }
        return found;
    }

    /** 读第一个存在的 report-task.txt（key=value 每行一项），取不到时返回空表 */
    private Map<String, String> readReportTask(PipelineExecutionContext context, String workspace, Set<String> secrets) {
        StringBuilder cmd = new StringBuilder("for f in");
        for (String file : REPORT_TASK_FILES) {
            cmd.append(' ').append(file);
        }
        cmd.append("; do if [ -f \"$f\" ]; then head -c 8192 \"$f\"; break; fi; done");
        Map<String, String> values = new HashMap<>();
        try {
            NodeCommandHelper.CommandResult read = nodeCommandHelper.captureOnBuildNode(context, cmd.toString(), workspace);
            if (read == null || !read.isSuccess() || read.getOutput() == null) {
                return values;
            }
            for (String line : ShellSecrets.mask(read.getOutput(), secrets).split("\\r?\\n")) {
                int eq = line.indexOf('=');
                if (eq > 0) {
                    values.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
                }
            }
        } catch (Exception e) {
            log.warn("读取 report-task.txt 失败: {}", e.getMessage());
        }
        return values;
    }

    private static String httpOnly(String url) {
        String u = trim(url);
        if (u == null || !(u.startsWith("http://") || u.startsWith("https://")) || u.length() > 2048) {
            return null;
        }
        return u;
    }

    private static String gateLabel(String gate) {
        switch (gate) {
            case GATE_OK:
                return "通过";
            case GATE_ERROR:
                return "未通过";
            case GATE_NONE:
                return "未等待门禁结果";
            default:
                return "未知（输出里没有门禁结果）";
        }
    }

    private static void putIfPresent(Map<String, String> map, String key, String value) {
        if (value != null && !value.isEmpty()) {
            map.put(key, value);
        }
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }

    private static StepExecutionResult configError(StepExecutionResult result, PipelineExecutionContext context, String message) {
        result.setErrorMessage(message);
        StageLogHelper.emitLine(context, "[错误] " + message);
        return result;
    }

    private static StepExecutionResult fail(StepExecutionResult result, PipelineExecutionContext context,
                                            StringBuilder logBuilder, String message) {
        StageLogHelper.appendKv(logBuilder, context, "结果", message);
        result.setLog(StageLogHelper.finalLog(context, logBuilder));
        result.setErrorMessage(message);
        return result;
    }

    @Override
    public Set<PipelineNodeKind> requiredNodeKinds() {
        return EnumSet.of(PipelineNodeKind.BUILD);
    }

    @Override
    public boolean supports(String stepType) {
        return TYPE.equalsIgnoreCase(stepType);
    }
}
