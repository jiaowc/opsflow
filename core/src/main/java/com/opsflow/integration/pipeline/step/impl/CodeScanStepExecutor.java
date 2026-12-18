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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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
 *   <li>门禁结果从输出里的 {@code QUALITY GATE STATUS: PASSED|FAILED} 取，项目和链接从 report-task.txt 取；
 *       工作目录跨构建保留，扫描前先删掉上一次留下的 report-task.txt，本次失败或没扫描时不会读到旧的项目和链接；</li>
 *   <li>扫描失败时按输出归类（{@code report.reason}：连不上、认证被拒、没有扫描器、找不到插件前缀、JDK 太低），错误信息附中文提示；</li>
 *   <li>门禁未通过时，在构建节点上用 curl 查本次未通过的条件（{@code report.gateConditions}），项目 key 只取本次输出里门禁失败行的链接，
 *       不用 report-task.txt（工作目录里可能是上一次扫描留下的）；查不到就跳过，不影响步骤结果；</li>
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
    /** 门禁失败行里本次分析的链接（Maven、Gradle 插件和 sonar-scanner 写法相同） */
    private static final Pattern GATE_FAILED_LINK = Pattern.compile("QUALITY GATE STATUS:\\s*FAILED\\s*-\\s*View details on (https?://\\S+)");
    private static final Pattern LINK_PROJECT_ID = Pattern.compile("[?&]id=([^&#\\s]+)");
    /** 能放进命令的项目 key（SonarQube 的 key 只允许这些字符） */
    private static final Pattern SAFE_PROJECT_KEY = Pattern.compile("[A-Za-z0-9_.:\\-]{1,400}");
    /** 能放进 curl 配置的 Token（SonarQube 生成的 Token 只有这些字符） */
    private static final Pattern SAFE_TOKEN = Pattern.compile("[A-Za-z0-9_\\-]+");
    static final String CONDITIONS_BEGIN = "__OPSFLOW_GATE_BEGIN__";
    static final String CONDITIONS_END = "__OPSFLOW_GATE_END__";
    static final String CONDITIONS_NO_CURL = "__OPSFLOW_GATE_NOCURL__";
    /** 未通过的条件最多记几条、每个值最多多少字符 */
    private static final int MAX_CONDITIONS = 10;
    private static final int CONDITION_VALUE_MAX_CHARS = 200;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    static final String REASON_UNREACHABLE = "unreachable";
    static final String REASON_UNAUTHORIZED = "unauthorized";
    static final String REASON_SCANNER_MISSING = "scanner_missing";
    static final String REASON_PLUGIN_PREFIX = "plugin_prefix";
    static final String REASON_JDK = "jdk";
    private static final Pattern SCANNER_NOT_FOUND = Pattern.compile("sonar-scanner:\\s*(command )?not found");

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
            String fullCommand = staleReportTaskCleanup()
                + (token != null ? ShellSecrets.exportSecretEnv(TOKEN_ENV, token) : "") + scanCommand;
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
                List<Map<String, String>> conditions = readGateConditions(context, workspace, hostUrl, token, output, secrets, logBuilder);
                if (!conditions.isEmpty()) {
                    report.put("report.gateConditions", MAPPER.writeValueAsString(conditions));
                }
                return fail(result, context, logBuilder, "质量门禁未通过"
                    + (conditions.isEmpty() ? "" : "（" + describeConditions(conditions) + "）")
                    + (dashboardUrl != null ? "，详情见 " + dashboardUrl : ""));
            }
            if (!run.isSuccess()) {
                String summary = failureSummary(output);
                if (summary == null) {
                    summary = ShellSecrets.mask(run.getErrorMessage(), secrets);
                }
                String reason = failureReason(output + "\n" + ShellSecrets.mask(run.getErrorMessage(), secrets));
                putIfPresent(report, "report.reason", reason);
                return fail(result, context, logBuilder, "代码扫描失败，退出码 " + run.getExitCode()
                    + (summary != null ? ": " + summary : "") + failureHint(reason, token != null, hostUrl));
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

    /** 按扫描输出归类失败原因；归不了类返回 null */
    static String failureReason(String text) {
        if (text == null) {
            return null;
        }
        String lower = text.toLowerCase();
        if (lower.contains("unsupportedclassversionerror") || lower.contains("class file version")) {
            return REASON_JDK;
        }
        if (lower.contains("no plugin found for prefix 'sonar'")) {
            return REASON_PLUGIN_PREFIX;
        }
        if (SCANNER_NOT_FOUND.matcher(lower).find()) {
            return REASON_SCANNER_MISSING;
        }
        if (lower.contains("not authorized")) {
            return REASON_UNAUTHORIZED;
        }
        if (lower.contains("can not be reached") || lower.contains("connection refused") || lower.contains("unknownhostexception")
                || lower.contains("no route to host") || lower.contains("connect timed out")) {
            return REASON_UNREACHABLE;
        }
        return null;
    }

    /** 失败原因对应的中文提示（接在错误信息末尾）；没有提示返回空串 */
    static String failureHint(String reason, boolean hasToken, String hostUrl) {
        if (reason == null) {
            return "";
        }
        switch (reason) {
            case REASON_JDK:
                return "。构建节点的 JDK 版本太低：sonar-maven-plugin 3.11 需要 JDK 11 及以上，可在扫描命令前切换 JAVA_HOME";
            case REASON_PLUGIN_PREFIX:
                return "。Maven 找不到 sonar 插件前缀：请在扫描命令里写插件完整坐标"
                    + "（org.sonarsource.scanner.maven:sonar-maven-plugin:<版本>:sonar），或在 settings.xml 的 pluginGroups 里加 org.sonarsource.scanner.maven";
            case REASON_SCANNER_MISSING:
                return "。构建节点没有安装 sonar-scanner，或不在 PATH 里：请在构建节点安装 sonar-scanner CLI，或改用 Maven / Gradle 插件";
            case REASON_UNAUTHORIZED:
                return hasToken
                    ? "。Token 无效、已过期，或这个账号没有「执行分析」权限，请在组件上点「检测」核对；"
                        + "扫描器提示里的 sonar.login / sonar.password 是旧参数名，平台已用环境变量 SONAR_TOKEN 传 Token，不需要另外配置"
                    : "。组件为无需认证：SonarQube 要给 Anyone 开全局「执行分析」权限，或给组件配 Token";
            case REASON_UNREACHABLE:
                return "。构建节点连不上 SonarQube（" + hostUrl + "）：请检查组件地址，以及构建节点到 SonarQube 的网络；"
                    + "组件「检测」是从平台服务端发起的，结果可能和构建节点不同";
            default:
                return "";
        }
    }

    /** 本次输出里门禁失败行链接中的项目 key；没有链接或 key 含不允许的字符时返回 null */
    static String failedGateProjectKey(String output) {
        String link = lastMatch(GATE_FAILED_LINK, output);
        if (link == null) {
            return null;
        }
        Matcher m = LINK_PROJECT_ID.matcher(link);
        if (!m.find()) {
            return null;
        }
        String key;
        try {
            key = URLDecoder.decode(m.group(1), StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return null;
        }
        return SAFE_PROJECT_KEY.matcher(key).matches() ? key : null;
    }

    /**
     * 门禁未通过时查本次未通过的条件：在构建节点上用 curl 访问 api/qualitygates/project_status（和扫描同一条网络路径），
     * Token 用 SONAR_TOKEN 经 curl 配置从标准输入传入，不出现在命令参数里。只认本次输出里的项目 key，查回的状态也必须是 ERROR；
     * 任何一步取不到都返回空表，只在日志里写一行。
     */
    private List<Map<String, String>> readGateConditions(PipelineExecutionContext context, String workspace, String hostUrl,
                                                         String token, String output, Set<String> secrets, StringBuilder logBuilder) {
        String projectKey = failedGateProjectKey(output);
        if (projectKey == null || hostUrl.contains("'") || (token != null && !SAFE_TOKEN.matcher(token).matches())) {
            return Collections.emptyList();
        }
        String url;
        try {
            url = hostUrl + "/api/qualitygates/project_status?projectKey=" + URLEncoder.encode(projectKey, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return Collections.emptyList();
        }
        String curl = "curl -sS -m 10 " + (token != null ? "-K - " : "") + "'" + url + "'";
        String cmd = (token != null ? ShellSecrets.exportSecretEnv(TOKEN_ENV, token) : "")
            + "if ! command -v curl >/dev/null 2>&1; then echo " + CONDITIONS_NO_CURL + "; exit 0; fi; "
            + "echo " + CONDITIONS_BEGIN + "; "
            + (token != null ? "printf 'user = \"%s:\"\\n' \"$" + TOKEN_ENV + "\" | " : "") + curl + "; "
            + "echo; echo " + CONDITIONS_END;
        String failure;
        try {
            NodeCommandHelper.CommandResult read = nodeCommandHelper.captureOnBuildNode(context, cmd, workspace);
            String text = read != null ? ShellSecrets.mask(read.getOutput(), secrets) : null;
            List<Map<String, String>> conditions = text != null ? parseGateConditions(text) : null;
            if (conditions != null) {
                if (!conditions.isEmpty()) {
                    StageLogHelper.appendKv(logBuilder, context, "未通过的条件", describeConditions(conditions));
                }
                return conditions;
            }
            failure = text != null && text.contains(CONDITIONS_NO_CURL) ? "构建节点没有 curl" : "SonarQube 没有返回本次的门禁条件";
        } catch (Exception e) {
            failure = ShellSecrets.mask(e.getMessage(), secrets);
        }
        StageLogHelper.appendKv(logBuilder, context, "门禁条件", "未取到门禁条件（" + failure + "），请在 SonarQube 项目页查看");
        return Collections.emptyList();
    }

    /** 解析标记行之间的 project_status 响应；状态不是 ERROR 或解析不了返回 null，否则返回未通过的条件（可能为空） */
    static List<Map<String, String>> parseGateConditions(String text) {
        int begin = text.indexOf(CONDITIONS_BEGIN);
        int end = text.indexOf(CONDITIONS_END, Math.max(begin, 0));
        if (begin < 0 || end < 0) {
            return null;
        }
        JsonNode status;
        try {
            status = MAPPER.readTree(text.substring(begin + CONDITIONS_BEGIN.length(), end).trim()).path("projectStatus");
        } catch (Exception e) {
            return null;
        }
        if (!GATE_ERROR.equals(status.path("status").asText())) {
            return null;
        }
        List<Map<String, String>> list = new ArrayList<>();
        for (JsonNode c : status.path("conditions")) {
            if (list.size() >= MAX_CONDITIONS) {
                break;
            }
            if (!GATE_ERROR.equals(c.path("status").asText())) {
                continue;
            }
            Map<String, String> item = new LinkedHashMap<>();
            item.put("metric", cutValue(c.path("metricKey").asText("")));
            item.put("comparator", cutValue(c.path("comparator").asText("")));
            item.put("threshold", cutValue(c.path("errorThreshold").asText("")));
            item.put("actual", cutValue(c.path("actualValue").asText("")));
            list.add(item);
        }
        return list;
    }

    private static String cutValue(String value) {
        return value.length() <= CONDITION_VALUE_MAX_CHARS ? value : value.substring(0, CONDITION_VALUE_MAX_CHARS) + "…";
    }

    /** 错误信息和日志里的条件说明：code_smells 为 517，要求 ≤ 0；…（最多列 3 条） */
    static String describeConditions(List<Map<String, String>> conditions) {
        List<String> parts = new ArrayList<>();
        for (Map<String, String> c : conditions) {
            if (parts.size() >= 3) {
                parts.add("等 " + conditions.size() + " 条");
                break;
            }
            String op = "GT".equals(c.get("comparator")) ? "≤" : "LT".equals(c.get("comparator")) ? "≥" : c.get("comparator");
            parts.add(c.get("metric") + " 为 " + c.get("actual") + "，要求 " + op + " " + c.get("threshold"));
        }
        return String.join("；", parts);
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

    /** 扫描前删掉工作目录里三个固定位置的 report-task.txt（上一次扫描留下的），只删这三个文件 */
    static String staleReportTaskCleanup() {
        return "rm -f " + String.join(" ", REPORT_TASK_FILES) + "; ";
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
