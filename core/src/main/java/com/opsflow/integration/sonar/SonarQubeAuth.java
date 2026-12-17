package com.opsflow.integration.sonar;

import com.opsflow.common.constant.ComponentAuthTypes;

import java.util.List;
import java.util.Map;

/**
 * SonarQube 组件的地址和 Token 取法（代码扫描步骤和组件「检测」共用）。
 * <p>SonarQube 只认 Token：依次取认证配置里的 token / apiKey / password（「账号密码」类型时把 Token 填在密码栏）；
 * 认证方式为「无需认证」时不取。</p>
 */
public final class SonarQubeAuth {

    public static final String COMPONENT_TYPE = "sonarqube";

    private static final List<String> TOKEN_KEYS = List.of("token", "apiKey", "password");

    private SonarQubeAuth() {
    }

    /** @return Token；无需认证或都为空时返回 null */
    public static String resolveToken(String authType, Map<String, String> config) {
        if (authType == null || authType.trim().isEmpty() || ComponentAuthTypes.isNone(authType) || config == null) {
            return null;
        }
        for (String key : TOKEN_KEYS) {
            String value = config.get(key);
            if (value != null && !value.trim().isEmpty()) {
                return value.trim();
            }
        }
        return null;
    }

    /** 去掉首尾空白和末尾的 /；不是 http(s) 地址时返回 null */
    public static String normalizeHostUrl(String url) {
        if (url == null) {
            return null;
        }
        String u = url.trim();
        if (!(u.startsWith("http://") || u.startsWith("https://"))) {
            return null;
        }
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }
}
