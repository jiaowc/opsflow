package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.integration.git.GitCredentialService;
import com.opsflow.integration.git.GitRepoUrlPolicy;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.PipelineNodeKind;
import com.opsflow.integration.pipeline.PipelineTemplateRenderer;
import com.opsflow.integration.pipeline.StageLogHelper;
import com.opsflow.integration.pipeline.WorkspacePathHelper;
import com.opsflow.integration.pipeline.report.JUnitReportParser;
import com.opsflow.integration.pipeline.report.JUnitSummary;
import com.opsflow.integration.pipeline.report.ReportCollector;
import com.opsflow.integration.pipeline.step.StepExecutionResult;
import com.opsflow.integration.pipeline.step.StepExecutor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 测试步骤（type=test，CI、CD 两个阶段都能用）：准备测试代码 → 在构建节点执行测试命令 → 取回 JUnit 报告汇总 → 判定。
 * <ul>
 *   <li>测试代码来源 codeSource：workspace（默认，用「拉取代码」拉下来的代码）、git（单独的测试仓库，
 *       同步到「工作目录-tests」，凭据写法与拉取代码相同）、none（不需要代码，在临时目录里执行，结束后删除）；</li>
 *   <li>判定：退出码非 0 或报告里有失败用例都算测试不通过；failMode=warn 时只提示、步骤仍成功；</li>
 *   <li>结果写进 reportData（report.* 键），成功失败都保存，前端在阶段详情里展示；</li>
 *   <li>回滚时跳过本步骤（见 NativePipelineExecutor.rollbackSkipReason）。</li>
 * </ul>
 * 参数约定见 docs 和 quality-steps-api.md。
 */
@Slf4j
@Component
public class TestStepExecutor implements StepExecutor {

    public static final String TYPE = "test";

    static final String SOURCE_WORKSPACE = "workspace";
    static final String SOURCE_GIT = "git";
    static final String SOURCE_NONE = "none";
    static final String MODE_FAIL = "fail";
    static final String MODE_WARN = "warn";

    /** 取回报告的总大小上限（原始字节）：8MB，base64 后约 11MB */
    static final long MAX_REPORT_BYTES = 8L * 1024 * 1024;

    static final String TEST_REPO_SUFFIX = "-tests";
    private static final String COMMIT_MARKER = "__OPSFLOW_TEST_REPO_COMMIT__=";
    /** mktemp -d 的输出只接受普通绝对路径 */
    private static final Pattern TEMP_DIR = Pattern.compile("/[A-Za-z0-9._/\\-]+");

    @Autowired
    private NodeCommandHelper nodeCommandHelper;

    @Autowired
    private GitCredentialService gitCredentialService;

    @Override
    public StepExecutionResult execute(String stepType, Map<String, String> stepParams, PipelineExecutionContext context) {
        StepExecutionResult result = new StepExecutionResult();
        result.setSuccess(false);
        result.setOutputData(new HashMap<>());

        String tempDir = null;
        try {
            // ---- 配置校验：填错了不白跑 ----
            String source = trimToDefault(stepParams.get("codeSource"), SOURCE_WORKSPACE).toLowerCase();
            if (!SOURCE_WORKSPACE.equals(source) && !SOURCE_GIT.equals(source) && !SOURCE_NONE.equals(source)) {
                return configError(result, context, "测试代码来源只能是 workspace、git 或 none");
            }
            String mode = trimToDefault(stepParams.get("failMode"), MODE_FAIL).toLowerCase();
            if (!MODE_FAIL.equals(mode) && !MODE_WARN.equals(mode)) {
                return configError(result, context, "测试不通过时的处理只能是 fail 或 warn");
            }
            String rawCommand = stepParams.get("testCommand");
            if (rawCommand == null || rawCommand.trim().isEmpty()) {
                return configError(result, context, "测试命令不能为空");
            }
            List<String> reportPatterns;
            Map<String, String> variables = PipelineTemplateRenderer.buildVariables(context, stepParams);
            String testCommand;
            String testRepo = null;
            String testBranch = null;
            try {
                reportPatterns = ReportCollector.parsePatterns(stepParams.get("reportPaths"));
                testCommand = BuildStepExecutor.renderBuildCommand(rawCommand.trim(), variables);
                if (SOURCE_GIT.equals(source)) {
                    testRepo = trimToDefault(stepParams.get("testRepo"), "");
                    if (testRepo.isEmpty()) {
                        throw new IllegalArgumentException("测试代码来源为测试仓库时，测试仓库地址不能为空");
                    }
                    if (!GitRepoUrlPolicy.isAllowed(testRepo)) {
                        throw new IllegalArgumentException(GitRepoUrlPolicy.MESSAGE + "，当前为: " + testRepo);
                    }
                    testBranch = BuildStepExecutor.renderBuildCommand(
                        trimToDefault(stepParams.get("testBranch"), "main"), variables);
                }
            } catch (IllegalArgumentException e) {
                return configError(result, context, e.getMessage());
            }

            String workspace = context.getWorkspace();
            String nodeDesc = nodeCommandHelper.describeBuildNode(context);
            StringBuilder logBuilder = StageLogHelper.start(context, "测试");
            StageLogHelper.appendKv(logBuilder, context, "执行节点", nodeDesc);
            StageLogHelper.appendKv(logBuilder, context, "测试代码来源", sourceLabel(source));
            StageLogHelper.appendKv(logBuilder, context, "测试不通过时", MODE_WARN.equals(mode) ? "只提示，继续执行后续步骤" : "流水线失败");

            // ---- 准备执行目录 ----
            String runDir;
            if (SOURCE_GIT.equals(source)) {
                if (workspace == null || workspace.trim().isEmpty()) {
                    return fail(result, context, logBuilder, "工作目录未解析，无法确定测试仓库的存放位置");
                }
                runDir = workspace + TEST_REPO_SUFFIX;
                StageLogHelper.appendKv(logBuilder, context, "测试仓库", testRepo);
                StageLogHelper.appendKv(logBuilder, context, "分支", testBranch);
                StageLogHelper.appendKv(logBuilder, context, "测试代码目录", runDir);
                String credLine = gitCredentialService.buildCredentialStoreLine(testRepo, null);
                if (credLine == null && (testRepo.startsWith("http://") || testRepo.startsWith("https://"))) {
                    StageLogHelper.appendKv(logBuilder, context, "凭据",
                        "未附带 Git 组件凭据（没有与仓库地址一致的启用组件，或组件未配置凭据），私有仓库会拉取失败");
                }
                StageLogHelper.appendSection(logBuilder, context, "拉取测试代码");
                String syncCommand = GitSyncCommand.build(testRepo,
                    WorkspacePathHelper.toRemoteShellPath(runDir),
                    WorkspacePathHelper.toRemoteShellPath(GitSyncCommand.parentPath(runDir)),
                    testBranch, false, credLine, COMMIT_MARKER);
                NodeCommandHelper.CommandResult sync = nodeCommandHelper.runOnBuildNode(context, syncCommand);
                StageLogHelper.appendCommandResult(logBuilder, context, sync);
                if (!sync.isSuccess()) {
                    return fail(result, context, logBuilder, sync.getErrorMessage() != null
                        ? "拉取测试仓库失败: " + sync.getErrorMessage()
                        : "拉取测试仓库失败，退出码: " + sync.getExitCode());
                }
                String commit = GitSyncCommand.extractCommitId(sync.getOutput(), COMMIT_MARKER);
                StageLogHelper.appendKv(logBuilder, context, "测试代码 Commit ID", commit);
            } else if (SOURCE_NONE.equals(source)) {
                NodeCommandHelper.CommandResult made = nodeCommandHelper.captureOnBuildNode(context, "mktemp -d", null);
                String dir = made.isSuccess() && made.getOutput() != null ? made.getOutput().trim() : "";
                if (!TEMP_DIR.matcher(dir).matches()) {
                    return fail(result, context, logBuilder, "在构建节点上创建临时目录失败"
                        + (made.getErrorMessage() != null ? ": " + made.getErrorMessage() : ""));
                }
                tempDir = dir;
                runDir = dir;
                StageLogHelper.appendKv(logBuilder, context, "执行目录", runDir + "（临时目录，结束后删除）");
            } else {
                if (workspace == null || workspace.trim().isEmpty() || !hasFiles(context, workspace)) {
                    return fail(result, context, logBuilder,
                        "工作目录里没有代码（" + (workspace == null ? "未解析" : workspace) + "）。"
                            + "只有 CD 阶段、没有「拉取代码」的流水线，请把测试代码来源改为「测试仓库」，或改为「不需要代码」");
                }
                runDir = workspace;
                StageLogHelper.appendKv(logBuilder, context, "执行目录", runDir);
            }

            // ---- 执行测试命令 ----
            if (context.getStepTimeoutSeconds() != null) {
                StageLogHelper.appendKv(logBuilder, context, "超时(秒)", String.valueOf(context.getStepTimeoutSeconds()));
            }
            StageLogHelper.appendCommand(logBuilder, context, testCommand);
            StageLogHelper.appendSection(logBuilder, context, "命令输出");
            log.info("执行测试命令: {} 在目录: {} 节点: {}", testCommand, runDir, nodeDesc);
            NodeCommandHelper.CommandResult run = nodeCommandHelper.runOnBuildNode(context, testCommand, runDir);
            StageLogHelper.appendCommandResult(logBuilder, context, run);

            // ---- 取回报告 ----
            JUnitSummary summary = new JUnitSummary();
            boolean reportsMissing = false;
            if (!reportPatterns.isEmpty()) {
                StageLogHelper.appendSection(logBuilder, context, "测试报告");
                NodeCommandHelper.CommandResult fetched = nodeCommandHelper.captureOnBuildNode(context,
                    ReportCollector.collectCommand(reportPatterns, MAX_REPORT_BYTES), runDir);
                ReportCollector.Collected collected = fetched.isSuccess()
                    ? ReportCollector.parseOutput(fetched.getOutput())
                    : new ReportCollector.Collected();
                for (Map.Entry<String, byte[]> file : collected.getFiles().entrySet()) {
                    if (!JUnitReportParser.parseInto(summary, file.getKey(), file.getValue())) {
                        StageLogHelper.emitLine(context, "[提示] 不是有效的 JUnit XML 报告，已跳过: " + file.getKey());
                    }
                }
                reportsMissing = collected.getFiles().isEmpty();
                appendSummary(logBuilder, context, summary, reportPatterns, reportsMissing, collected.isSizeLimited());
            }
            result.setReportData(summary.toReportData(mode, reportsMissing));

            // ---- 判定 ----
            String problem = null;
            if (summary.getFiles() > 0 && summary.getFailed() > 0) {
                problem = "测试未通过：共 " + summary.getTotal() + "，失败 " + summary.getFailed()
                    + "，跳过 " + summary.getSkipped()
                    + (run.isSuccess() ? "" : "（测试命令退出码 " + run.getExitCode() + "）");
            } else if (!run.isSuccess()) {
                problem = "测试命令执行失败，退出码 " + run.getExitCode()
                    + (run.getErrorMessage() != null ? ": " + run.getErrorMessage() : "");
            }
            if (problem != null && MODE_FAIL.equals(mode)) {
                return fail(result, context, logBuilder, problem);
            }
            if (problem != null) {
                StageLogHelper.appendKv(logBuilder, context, "结果", problem + "；按设置只提示，继续执行后续步骤");
            } else {
                StageLogHelper.appendKv(logBuilder, context, "结果", "测试通过");
            }
            result.setLog(StageLogHelper.finalLog(context, logBuilder));
            result.setSuccess(true);
        } catch (Exception e) {
            log.error("测试步骤执行异常", e);
            result.setErrorMessage("测试步骤执行异常: " + e.getMessage());
            StageLogHelper.emitLine(context, "[异常] " + e.getMessage());
        } finally {
            if (tempDir != null) {
                try {
                    nodeCommandHelper.captureOnBuildNode(context, "rm -rf " + NodeCommandHelper.shellQuote(tempDir), null);
                } catch (Exception e) {
                    log.warn("删除构建节点临时目录失败: {}", tempDir, e);
                }
            }
        }
        return result;
    }

    /** 工作目录里有没有文件（只读目录项，不递归） */
    private boolean hasFiles(PipelineExecutionContext context, String workspace) {
        NodeCommandHelper.CommandResult listed = nodeCommandHelper.captureOnBuildNode(context, "ls -A", workspace);
        return listed.isSuccess() && listed.getOutput() != null && !listed.getOutput().trim().isEmpty();
    }

    private static void appendSummary(StringBuilder logBuilder, PipelineExecutionContext context, JUnitSummary summary,
                                      List<String> patterns, boolean reportsMissing, boolean sizeLimited) {
        if (reportsMissing) {
            StageLogHelper.appendKv(logBuilder, context, "报告", "没有找到报告文件（" + String.join(", ", patterns)
                + "），只按测试命令的退出码判断");
            return;
        }
        StageLogHelper.appendKv(logBuilder, context, "报告文件", summary.getFiles() + " 个"
            + (summary.getBadFiles() > 0 ? "，另有 " + summary.getBadFiles() + " 个无法解析" : "")
            + (sizeLimited ? "，报告总大小超过 8MB，其余文件未读取" : ""));
        StageLogHelper.appendKv(logBuilder, context, "用例", "共 " + summary.getTotal() + "，通过 " + summary.getPassed()
            + "，失败 " + summary.getFailed() + "，跳过 " + summary.getSkipped());
        for (JUnitSummary.FailedCase c : summary.getFailedCases()) {
            StageLogHelper.emitLine(context, "[失败] " + (c.getSuite() != null ? c.getSuite() + " > " : "") + c.getName()
                + (c.getMessage() != null ? "：" + firstLine(c.getMessage()) : ""));
        }
        if (summary.isTruncated()) {
            StageLogHelper.emitLine(context, "[提示] 失败用例超过 " + JUnitSummary.MAX_FAILED_CASES + " 个，其余见上面的命令输出");
        }
    }

    private static String firstLine(String text) {
        int nl = text.indexOf('\n');
        return nl < 0 ? text : text.substring(0, nl);
    }

    private static String sourceLabel(String source) {
        if (SOURCE_GIT.equals(source)) {
            return "测试仓库";
        }
        if (SOURCE_NONE.equals(source)) {
            return "不需要代码（临时目录）";
        }
        return "工作目录（拉取代码的结果）";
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

    private static String trimToDefault(String value, String defaultValue) {
        return value == null || value.trim().isEmpty() ? defaultValue : value.trim();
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
