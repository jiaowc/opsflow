package com.opsflow.integration.git;

import com.opsflow.common.exception.BusinessException;
import org.springframework.util.StringUtils;

import java.util.regex.Pattern;

/**
 * 允许的 Git 仓库地址格式：http(s)://、ssh://、user@host:path（scp 格式）。
 * <p>
 * 拒绝以 {@code -} 开头的地址（会被 git 当成参数，如 {@code --upload-pack=}）、{@code file://} 和本地路径
 * （能读平台机或构建节点上别的仓库）、{@code ext::} 等其它传输方式，以及带空白或控制字符的地址。
 * 保存服务时校验，拉分支和拉代码时再校验一次，覆盖库里已存的老数据。
 */
public final class GitRepoUrlPolicy {

    public static final String MESSAGE = "仓库地址只支持 http(s)://、ssh:// 或 git@host:path 格式";

    private static final Pattern HTTP = Pattern.compile("^https?://[^/?#]+(/.*)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SSH = Pattern.compile("^ssh://([^@/\\s]+@)?[A-Za-z0-9.\\[\\]-]+(:\\d+)?/.+$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SCP = Pattern.compile("^[A-Za-z0-9._-]+@[A-Za-z0-9.-]+:(?!/{2})[^\\s]+$");

    private GitRepoUrlPolicy() {
    }

    public static boolean isAllowed(String gitRepo) {
        if (!StringUtils.hasText(gitRepo)) {
            return false;
        }
        String repo = gitRepo.trim();
        if (repo.startsWith("-") || repo.contains("::") || hasWhitespaceOrControl(repo)) {
            return false;
        }
        return HTTP.matcher(repo).matches() || SSH.matcher(repo).matches() || SCP.matcher(repo).matches();
    }

    /**
     * @throws BusinessException 地址不是允许的格式
     */
    public static void assertAllowed(String gitRepo) {
        if (!isAllowed(gitRepo)) {
            throw new BusinessException(MESSAGE);
        }
    }

    private static boolean hasWhitespaceOrControl(String repo) {
        for (int i = 0; i < repo.length(); i++) {
            char c = repo.charAt(i);
            if (Character.isWhitespace(c) || Character.isISOControl(c)) {
                return true;
            }
        }
        return false;
    }
}
