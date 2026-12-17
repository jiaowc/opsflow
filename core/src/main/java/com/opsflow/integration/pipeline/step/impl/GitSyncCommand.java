package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.ShellSecrets;

/**
 * 在构建节点上把一个 Git 仓库同步到指定目录的命令（「拉取代码」和「测试」步骤的测试仓库共用）。
 * <p>幂等：目录里没有 .git 就 clone，然后 fetch 并强制切到远端最新提交、清理未跟踪文件，
 * 不依赖本地分支状态；被 .gitignore 忽略的构建缓存保留。仓库地址不带凭据，
 * token 只写进本次命令的临时 credential store 文件（{@link ShellSecrets#secretFile}），命令结束即删除。</p>
 */
final class GitSyncCommand {

    /** 先清空全局/系统配置的 helper，再只使用本次的临时 store 文件 */
    static final String CRED_HELPER_OPTS = "-c credential.helper= -c credential.helper=\"store --file=$CRED\"";
    static final String CRED_HEREDOC_EOF = "__OPSFLOW_GIT_CRED_EOF__";

    private GitSyncCommand() {
    }

    /**
     * 生成临时 credential store 的准备脚本：只有 mktemp 在 umask 077 的子 shell 里执行（文件 600），
     * 不影响后续 checkout 出来的文件权限；EXIT trap 保证成功/失败都会删除。
     * 存储行经过 URL 编码，不含换行和单引号，quoted heredoc 内不会发生变量展开。
     */
    static String credentialSetup(String credLine) {
        if (credLine == null) {
            return "";
        }
        return ShellSecrets.secretFile("CRED", credLine, CRED_HEREDOC_EOF);
    }

    /**
     * @param gitRepo         仓库地址（不带凭据，已通过 GitRepoUrlPolicy 检查）
     * @param remoteWorkspace 目标目录（远端 shell 写法，见 WorkspacePathHelper.toRemoteShellPath）
     * @param remoteParent    目标目录的上级目录（同上）
     * @param ref             分支或 tag 名
     * @param isTag           ref 是否为 tag
     * @param credLine        credential store 行，可为 null（不带凭据）
     * @param commitMarker    最后输出「marker + 提交号」，供调用方取回提交号
     */
    static String build(String gitRepo, String remoteWorkspace, String remoteParent, String ref, boolean isTag,
                        String credLine, String commitMarker) {
        String repoQuoted = NodeCommandHelper.shellQuote(gitRepo);
        String checkoutCommand = isTag
            ? "git checkout -f --detach " + NodeCommandHelper.shellQuote("refs/tags/" + ref)
            : "git checkout -f -B " + NodeCommandHelper.shellQuote(ref) + " " + NodeCommandHelper.shellQuote("refs/remotes/origin/" + ref);

        String git = credLine != null ? "git " + CRED_HELPER_OPTS : "git";

        // 存量工作区执行一次 set-url 即把旧的带凭据 URL 从 .git/config 中清洗掉
        return "set -e; " + credentialSetup(credLine)
            + "mkdir -p " + remoteParent + "; "
            + "if [ ! -d " + remoteWorkspace + "/.git ]; then rm -rf " + remoteWorkspace + " && " + git + " clone --no-checkout -- " + repoQuoted + " " + remoteWorkspace + "; fi; "
            + "cd " + remoteWorkspace + "; "
            + "git remote set-url -- origin " + repoQuoted + "; "
            + "rm -f .git/index.lock; "
            + git + " fetch --prune --force --tags origin '+refs/heads/*:refs/remotes/origin/*'; "
            + checkoutCommand + "; "
            + "git reset --hard HEAD; "
            + "git clean -ffd; "
            + "printf '" + commitMarker + "' && git rev-parse HEAD";
    }

    /** 从命令输出里取出提交号；没有时返回空串 */
    static String extractCommitId(String output, String marker) {
        if (output == null) {
            return "";
        }
        int idx = output.lastIndexOf(marker);
        if (idx < 0) {
            return "";
        }
        return output.substring(idx + marker.length()).trim();
    }

    /** 路径的上级目录；没有斜杠时返回 "." */
    static String parentPath(String path) {
        String normalized = path == null ? "" : path.trim();
        int slash = normalized.lastIndexOf('/');
        if (slash <= 0) {
            return ".";
        }
        return normalized.substring(0, slash);
    }
}
