package com.opsflow.integration.registry;

import lombok.Data;

/**
 * 一个镜像仓库组件解析后的连接信息：调用 HTTP API 和 docker login 都用它。
 * <p>不要打印本对象（toString 已排除密码）。</p>
 */
@Data
public class RegistryConnection {

    private Long componentId;
    private String type;
    /** 带 scheme 的 API 根地址，如 https://harbor.local */
    private String baseUrl;
    /** docker login 目标主机（含端口） */
    private String host;
    /** 主机后的路径前缀（如 Docker Hub 的组织名）；Harbor 恒为空 */
    private String pathPrefix = "";
    private String username;
    @lombok.ToString.Exclude
    private String password;

    public boolean hasCredentials() {
        return username != null && !username.isEmpty() && password != null && !password.isEmpty();
    }
}
