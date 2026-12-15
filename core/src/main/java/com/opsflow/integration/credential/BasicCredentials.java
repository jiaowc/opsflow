package com.opsflow.integration.credential;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Map;

/**
 * 从组件认证信息里取出 HTTP Basic / docker login 用的用户名和密码。
 * <p>账号密码直接取；Token、API Key 认证时密码位是 token / apiKey，用户名缺省为 admin（与 Harbor 等客户端一致）。</p>
 */
@Getter
@AllArgsConstructor
public class BasicCredentials {

    private final String username;
    private final String password;

    /**
     * @return 认证类型不支持、或用户名 / 密码为空时返回 null
     */
    public static BasicCredentials from(ResolvedAuth auth) {
        if (auth == null || !auth.hasAuth()) {
            return null;
        }
        return from(auth.getAuthType(), auth.getAuthConfig());
    }

    /**
     * @return 认证类型不支持、或用户名 / 密码为空时返回 null
     */
    public static BasicCredentials from(String authType, Map<String, String> config) {
        if (authType == null || config == null) {
            return null;
        }
        String username;
        String password;
        switch (authType) {
            case "username_password":
                username = config.get("username");
                password = config.get("password");
                break;
            case "token":
                username = config.getOrDefault("username", "admin");
                password = config.get("token");
                break;
            case "api_key":
                username = config.getOrDefault("username", "admin");
                password = config.get("apiKey");
                break;
            default:
                return null;
        }
        if (username == null || password == null || username.isEmpty() || password.isEmpty()) {
            return null;
        }
        return new BasicCredentials(username, password);
    }

    /** 只用于判断「是不是支持的认证类型」，供报错文案区分 */
    public static boolean isSupportedType(String authType) {
        return "username_password".equals(authType) || "token".equals(authType) || "api_key".equals(authType);
    }
}
