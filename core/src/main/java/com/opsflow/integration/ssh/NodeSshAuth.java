package com.opsflow.integration.ssh;

import lombok.Data;

/**
 * 连接节点时实际使用的 SSH 认证信息：节点自己保存的，或从关联凭据取的。
 * error 不为空表示无法连接（缺用户名、凭据已删除或已禁用等），内容直接作为失败原因展示。
 */
@Data
public class NodeSshAuth {
    /** password 或 private_key */
    private String authType;
    private String username;
    private String password;
    private String privateKey;
    private String passphrase;
    private String error;

    static NodeSshAuth fail(String error) {
        NodeSshAuth auth = new NodeSshAuth();
        auth.setError(error);
        return auth;
    }
}
