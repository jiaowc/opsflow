package com.opsflow.integration.git;

import com.opsflow.dao.model.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Git 仓库地址与 Git 组件地址的比较规则。
 * <p>
 * 组件凭据只能发给组件地址所指的那台主机：拉分支（GitLab API / git ls-remote）和流水线拉代码共用这套判断。
 */
final class GitRepoHosts {

    static final String GITHUB_HOST = "github.com";

    private static final Pattern HTTP_AUTHORITY = Pattern.compile("^https?://([^/?#]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern SCP_LIKE = Pattern.compile("^(?:[^@/]+@)?([^:/]+):(?!//).+");
    private static final Pattern SSH_URL = Pattern.compile("^ssh://(?:[^@/]+@)?([^:/]+)(?::\\d+)?/.+", Pattern.CASE_INSENSITIVE);

    private GitRepoHosts() {
    }

    /**
     * 组件是否就是这个仓库所在的 Git 服务：
     * <ul>
     *   <li>http(s) 仓库：主机和端口都要与组件地址一致（见 {@link #sameAuthority}）；</li>
     *   <li>SSH 仓库（git@host:path、ssh://host/path）：端口与 HTTP 无关，只比较主机；</li>
     *   <li>未填地址的 GitHub 组件视为 https://github.com。</li>
     * </ul>
     */
    static boolean matchesComponent(Component component, String gitRepo) {
        if (component == null || !StringUtils.hasText(gitRepo)) {
            return false;
        }
        URI componentUri = componentUri(component);
        if (componentUri == null || componentUri.getHost() == null) {
            return false;
        }
        String repo = gitRepo.trim();
        String httpAuthority = httpAuthority(repo);
        if (httpAuthority != null) {
            return sameAuthority(componentUri, httpAuthority);
        }
        String sshHost = sshHost(repo);
        return sshHost != null && componentUri.getHost().equalsIgnoreCase(sshHost);
    }

    /** 仓库是否在 github.com 上（按主机精确比较，不能用「地址里包含 github.com」判断） */
    static boolean isGitHubRepo(String gitRepo) {
        if (!StringUtils.hasText(gitRepo)) {
            return false;
        }
        String repo = gitRepo.trim();
        String host = null;
        String httpAuthority = httpAuthority(repo);
        if (httpAuthority != null) {
            host = stripUserAndPort(httpAuthority);
        } else {
            host = sshHost(repo);
        }
        return GITHUB_HOST.equalsIgnoreCase(host);
    }

    /**
     * 组件地址与仓库地址的 host[:port] 是否指向同一处；仓库地址可能带 user@ 前缀，
     * 未写端口时按各自协议的默认端口比较。
     */
    static boolean sameAuthority(URI componentUri, String repoAuthority) {
        if (componentUri == null || componentUri.getHost() == null || repoAuthority == null) {
            return false;
        }
        String authority = repoAuthority.substring(repoAuthority.lastIndexOf('@') + 1);
        String repoHost = authority;
        int repoPort = -1;
        int colon = authority.lastIndexOf(':');
        if (colon > 0 && authority.indexOf(']') < colon) {
            try {
                repoPort = Integer.parseInt(authority.substring(colon + 1));
                repoHost = authority.substring(0, colon);
            } catch (NumberFormatException ignored) {
                // 不是端口，按整体当主机名
            }
        }
        if (!componentUri.getHost().equalsIgnoreCase(repoHost)) {
            return false;
        }
        int componentPort = componentUri.getPort();
        if (componentPort == repoPort) {
            return true;
        }
        int defaultPort = "http".equalsIgnoreCase(componentUri.getScheme()) ? 80 : 443;
        // 一边省略端口时，只有另一边是默认端口（80/443）才算同一地址
        if (componentPort == -1) {
            return repoPort == 80 || repoPort == 443;
        }
        return repoPort == -1 && componentPort == defaultPort;
    }

    /** GitLab 部署在子路径（如 https://host/gitlab）时，从仓库路径里去掉这段前缀。 */
    static String stripContextPath(String contextPath, String repoPath) {
        if (contextPath == null || repoPath == null) {
            return repoPath;
        }
        String prefix = contextPath.replaceAll("^/+|/+$", "");
        if (!prefix.isEmpty() && repoPath.startsWith(prefix + "/")) {
            return repoPath.substring(prefix.length() + 1);
        }
        return repoPath;
    }

    private static URI componentUri(Component component) {
        String url = component.getUrl();
        if (!StringUtils.hasText(url)) {
            return "github".equalsIgnoreCase(component.getType()) ? URI.create("https://" + GITHUB_HOST) : null;
        }
        try {
            return URI.create(url.trim().replaceAll("/+$", ""));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String httpAuthority(String repo) {
        Matcher m = HTTP_AUTHORITY.matcher(repo);
        return m.find() ? m.group(1) : null;
    }

    private static String sshHost(String repo) {
        Matcher url = SSH_URL.matcher(repo);
        if (url.matches()) {
            return url.group(1);
        }
        if (repo.contains("://")) {
            return null;
        }
        Matcher scp = SCP_LIKE.matcher(repo);
        return scp.matches() ? scp.group(1) : null;
    }

    private static String stripUserAndPort(String authority) {
        String hostPort = authority.substring(authority.lastIndexOf('@') + 1);
        int colon = hostPort.lastIndexOf(':');
        return colon > 0 && hostPort.indexOf(']') < colon ? hostPort.substring(0, colon) : hostPort;
    }
}
