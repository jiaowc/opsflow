package com.opsflow.integration.oidc;

/** OIDC 登录、测试连接失败，消息给用户或管理员看（不含令牌、密钥） */
public class OidcException extends Exception {

    public OidcException(String message) {
        super(message);
    }

    public OidcException(String message, Throwable cause) {
        super(message, cause);
    }
}
