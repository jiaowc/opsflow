package com.opsflow.integration.registry;

/**
 * 镜像仓库地址与镜像全名的解析工具（纯函数，不依赖 Spring）。
 */
public final class RegistryAddress {

    private RegistryAddress() {
    }

    /** 去掉 scheme（http:// / https://）和首尾空白 */
    public static String stripScheme(String url) {
        if (url == null) {
            return null;
        }
        String normalized = url.trim();
        if (normalized.contains("://")) {
            normalized = normalized.substring(normalized.indexOf("://") + 3);
        }
        return normalized;
    }

    /**
     * 组件地址里的主机（含端口），即 docker login 的目标。
     * 例：https://harbor.local:8443/harbor/projects → harbor.local:8443
     */
    public static String extractHost(String url) {
        String normalized = stripScheme(url);
        if (normalized == null || normalized.isEmpty()) {
            return null;
        }
        int slash = normalized.indexOf('/');
        if (slash > 0) {
            normalized = normalized.substring(0, slash);
        } else if (slash == 0) {
            return null;
        }
        return normalized.isEmpty() ? null : normalized;
    }

    /**
     * 组件地址里主机后面的路径前缀（去掉首尾 /）。
     * 例：https://docker.io/myorg/ → myorg；没有路径时返回空串。
     */
    public static String extractPathPrefix(String url) {
        String normalized = stripScheme(url);
        if (normalized == null || normalized.isEmpty()) {
            return "";
        }
        int slash = normalized.indexOf('/');
        if (slash <= 0) {
            return "";
        }
        String path = normalized.substring(slash + 1);
        while (path.startsWith("/")) {
            path = path.substring(1);
        }
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return path;
    }

    /**
     * 镜像全名的第一段（仓库主机）。没有 / 时返回 null，调用方回退到默认仓库。
     */
    public static String extractRegistryFromImage(String imageFullName) {
        if (imageFullName == null || imageFullName.trim().isEmpty()) {
            return null;
        }
        String image = stripScheme(imageFullName);
        int slash = image.indexOf('/');
        if (slash <= 0) {
            return null;
        }
        return image.substring(0, slash);
    }

    /** 组件地址补全 scheme，用于调用仓库 HTTP API；没写 scheme 时按 https */
    public static String toBaseUrl(String url) {
        if (url == null) {
            return null;
        }
        String base = url.trim();
        if (!base.contains("://")) {
            base = "https://" + base;
        }
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base;
    }
}
