package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.integration.git.GitRepoUrlPolicy;
import com.opsflow.integration.git.GitCredentialService;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.PipelineNodeKind;
import com.opsflow.integration.pipeline.StageLogHelper;
import com.opsflow.integration.pipeline.WorkspacePathHelper;
import com.opsflow.integration.pipeline.step.StepExecutor;
import com.opsflow.integration.pipeline.step.StepExecutionResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Git代码拉取步骤执行器
 */
@Slf4j
@Component
public class CheckoutStepExecutor implements StepExecutor {

    @Autowired
    private NodeCommandHelper nodeCommandHelper;

    @Autowired
    private GitCredentialService gitCredentialService;

    @Override
    public StepExecutionResult execute(String stepType, Map<String, String> stepParams, PipelineExecutionContext context) {
        StepExecutionResult result = new StepExecutionResult();
        result.setSuccess(false);
        result.setOutputData(new HashMap<>());

        try {
            String workspace = context.getWorkspace();
            String gitRepo = stepParams.getOrDefault("gitRepo", context.getService().getGitRepo());
            String branch = stepParams.getOrDefault("branch", context.getService().getBranch());
            Long componentId = context.getService() != null ? context.getService().getComponentId() : null;

            if (gitRepo == null || gitRepo.isEmpty()) {
                result.setErrorMessage("Git仓库地址不能为空");
                return result;
            }

            if (branch == null || branch.isEmpty()) {
                result.setErrorMessage("分支名称不能为空");
                return result;
            }
            // 库里可能存着旧版本保存的不合规地址（如 file://、本地路径），拉代码前再校验一次
            if (!GitRepoUrlPolicy.isAllowed(gitRepo)) {
                result.setErrorMessage(GitRepoUrlPolicy.MESSAGE + "，当前为: " + gitRepo);
                return result;
            }
            // 服务指定的组件已被删除：直接失败，不再不带凭据去拉
            if (gitCredentialService.isComponentDeleted(componentId)) {
                result.setErrorMessage("服务关联的 Git 组件（ID " + componentId + "）已被删除，请在服务里重新选择组件");
                return result;
            }

            String remoteWorkspace = WorkspacePathHelper.toRemoteShellPath(workspace);
            String remoteParent = WorkspacePathHelper.toRemoteShellPath(GitSyncCommand.parentPath(workspace));
            boolean isTag = "tag".equalsIgnoreCase(stepParams.get("gitType"));
            // 仓库 URL 不带凭据：clone / set-url 写进 .git/config 的都是原始地址，
            // token 只写入本次命令的临时 credential store 文件，命令结束即删除
            String credLine = gitCredentialService.buildCredentialStoreLine(gitRepo, componentId);
            String commitMarker = "__OPSFLOW_COMMIT_ID__=";
            String nodeDesc = nodeCommandHelper.describeBuildNode(context);

            StringBuilder logBuilder = StageLogHelper.start(context, "拉取代码");
            StageLogHelper.appendKv(logBuilder, context, "执行节点", nodeDesc);
            StageLogHelper.appendKv(logBuilder, context, "工作目录", workspace);
            StageLogHelper.appendKv(logBuilder, context, "仓库", gitRepo);
            StageLogHelper.appendKv(logBuilder, context, "分支/Tag", branch);
            if (credLine == null && (gitRepo.startsWith("http://") || gitRepo.startsWith("https://"))) {
                // 组件凭据只发给与组件地址一致的主机，拿不到时在日志里写明，私有仓库失败时用户能看到原因
                StageLogHelper.appendKv(logBuilder, context, "凭据",
                    "未附带 Git 组件凭据（没有与仓库地址一致的启用组件，或组件未配置凭据），私有仓库会拉取失败");
            }
            StageLogHelper.appendKv(logBuilder, context, "操作",
                "若目录无 .git 则 clone；然后 fetch 并强制切到远端最新提交，清理未跟踪文件");
            // 不回显完整命令（含临时凭据文件内容），日志只出现原始仓库地址
            StageLogHelper.appendCommand(logBuilder, context,
                "git fetch --prune --force --tags && git checkout -f " + (isTag ? "tag " : "") + branch + " && git clean -ffd");
            StageLogHelper.appendSection(logBuilder, context, "命令输出");

            // 幂等拉取：复用已有仓库只做 fetch，然后强制切到远端最新提交并清理未跟踪文件，
            // 不依赖本地分支状态，远端强推、工作区残留改动都不会导致失败；被 .gitignore 忽略的构建缓存保留
            String command = GitSyncCommand.build(gitRepo, remoteWorkspace, remoteParent, branch, isTag, credLine, commitMarker);

            NodeCommandHelper.CommandResult cmdResult = nodeCommandHelper.runOnBuildNode(context, command);
            StageLogHelper.appendCommandResult(logBuilder, context, cmdResult);
            result.setLog(StageLogHelper.finalLog(context, logBuilder));

            if (!cmdResult.isSuccess()) {
                result.setErrorMessage(cmdResult.getErrorMessage() != null
                    ? cmdResult.getErrorMessage()
                    : "Git操作失败，退出码: " + cmdResult.getExitCode());
                return result;
            }

            String commitId = GitSyncCommand.extractCommitId(cmdResult.getOutput(), commitMarker);
            StageLogHelper.appendKv(logBuilder, context, "Commit ID", commitId);
            result.setLog(StageLogHelper.finalLog(context, logBuilder));
            result.getOutputData().put("commitId", commitId);
            result.getOutputData().put("workspace", workspace);

            result.setSuccess(true);
            log.info("Git代码拉取成功，Commit ID: {}", commitId);

        } catch (Exception e) {
            log.error("Git代码拉取失败", e);
            result.setErrorMessage("Git代码拉取失败: " + e.getMessage());
            StageLogHelper.emitLine(context, "[异常] " + e.getMessage());
        }

        return result;
    }

    /** 临时 credential store 的准备脚本，见 {@link GitSyncCommand#credentialSetup} */
    static String credentialSetup(String credLine) {
        return GitSyncCommand.credentialSetup(credLine);
    }

    @Override
    public Set<PipelineNodeKind> requiredNodeKinds() {
        return EnumSet.of(PipelineNodeKind.BUILD);
    }

    @Override
    public boolean supports(String stepType) {
        return "checkout".equalsIgnoreCase(stepType);
    }
}
