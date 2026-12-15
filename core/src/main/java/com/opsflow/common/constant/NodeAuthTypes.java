package com.opsflow.common.constant;

/**
 * 节点 SSH 认证方式（build_node.auth_type）。
 */
public final class NodeAuthTypes {

    /** 节点上保存 SSH 密码 */
    public static final String PASSWORD = "password";

    /** 节点上保存 SSH 私钥（可带口令） */
    public static final String PRIVATE_KEY = "private_key";

    /** 关联凭据：用户名、密码或私钥从凭据（ssh_password / ssh_key）取 */
    public static final String CREDENTIAL = "credential";

    /** 节点可以关联的凭据类型 */
    public static final String CREDENTIAL_SSH_PASSWORD = "ssh_password";
    public static final String CREDENTIAL_SSH_KEY = "ssh_key";

    private NodeAuthTypes() {
    }

    public static boolean isSshCredentialType(String credentialType) {
        return CREDENTIAL_SSH_PASSWORD.equals(credentialType) || CREDENTIAL_SSH_KEY.equals(credentialType);
    }
}
