package com.opsflow.common.util;

import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 用管理员填的「OpsFlow 访问地址」拼通知里的链接。
 * <p>管理员可能照旧示例填了带页面的地址（如 {@code http://opsflow.internal:8080/tasks}），也可能部署在反向代理的
 * 子路径下（如 {@code https://example.com/opsflow}）。这里统一取出根地址：去掉查询串、锚点、末尾的 {@code /}
 * 和最后一段已知的页面地址，其余路径保留。</p>
 */
public final class PortalUrls {

    /** 会出现在地址栏里的页面地址（核心和扩展的页面、登录页），只在它是最后一段时去掉 */
    private static final Set<String> PAGES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "statistics", "pipeline", "projects", "services", "environments", "clusters", "nodes", "users",
            "pipeline-views", "pipeline-config", "credentials", "authentication", "security", "system", "ldap",
            "tasks", "approval", "audit", "license", "branding", "integrations",
            "index.html", "login.html", "dashboard.html")));

    private PortalUrls() {
    }

    /** 根地址，末尾不带 {@code /}；没填时返回 null */
    public static String root(String portalUrl) {
        if (!StringUtils.hasText(portalUrl)) {
            return null;
        }
        String url = trimSlashes(portalUrl.trim().split("[?#]", 2)[0]);
        int scheme = url.indexOf("://");
        int slash = url.lastIndexOf('/');
        // 只在主机名之后还有路径时判断最后一段，避免把主机名当成页面
        if (slash > (scheme >= 0 ? scheme + 2 : 0)
                && PAGES.contains(url.substring(slash + 1).toLowerCase(Locale.ROOT))) {
            url = trimSlashes(url.substring(0, slash));
        }
        return url.isEmpty() ? null : url;
    }

    /** 根地址 + 站内路径（以 {@code /} 开头，空串表示首页）；没填访问地址时返回 null */
    public static String link(String portalUrl, String path) {
        String root = root(portalUrl);
        return root == null ? null : root + path;
    }

    /** 是不是完整的 http / https 地址，保存访问地址、接口地址前校验 */
    public static boolean isHttpUrl(String url) {
        try {
            URI uri = URI.create(url.trim());
            return uri.getHost() != null
                    && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String trimSlashes(String url) {
        String result = url;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}
