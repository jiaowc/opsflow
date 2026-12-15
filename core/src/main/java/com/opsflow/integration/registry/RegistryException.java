package com.opsflow.integration.registry;

/**
 * 镜像仓库访问失败（配置缺失、认证失败、取临时 token 失败等），消息可直接展示给用户。
 */
public class RegistryException extends RuntimeException {

    public RegistryException(String message) {
        super(message);
    }

    public RegistryException(String message, Throwable cause) {
        super(message, cause);
    }
}
