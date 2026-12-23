package com.opsflow.common.constant;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 组件手填认证的类型，以及每种类型在 auth_config 里允许保存的字段。
 * <p>字段按各读取方实际用到的键列出（Git、镜像仓库、Nexus、K8s 连通性测试等）；
 * 改认证方式时不在列表里的字段会被丢掉，避免旧密钥残留。</p>
 */
public final class ComponentAuthTypes {

    /** 无需认证：不保存 auth_config，读取时按匿名处理 */
    public static final String NONE = "none";

    private static final Map<String, Set<String>> CONFIG_KEYS = new HashMap<>();

    static {
        CONFIG_KEYS.put(NONE, Collections.emptySet());
        CONFIG_KEYS.put("username_password", keys("username", "password"));
        CONFIG_KEYS.put("token", keys("token", "username"));
        CONFIG_KEYS.put("api_key", keys("apiKey", "username"));
        CONFIG_KEYS.put("oauth", keys("clientId", "clientSecret", "token"));
        CONFIG_KEYS.put("kubeconfig", keys("configContent", "configFile", "kubeconfig"));
        CONFIG_KEYS.put("ssh_key", keys("username", "privateKey", "passphrase"));
    }

    private ComponentAuthTypes() {
    }

    private static Set<String> keys(String... names) {
        return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(names)));
    }

    public static boolean isNone(String authType) {
        return authType != null && NONE.equalsIgnoreCase(authType.trim());
    }

    public static boolean isSupported(String authType) {
        return authType != null && CONFIG_KEYS.containsKey(authType.trim());
    }

    /** 该类型允许保存的字段；不认识的类型返回空集合 */
    public static Set<String> allowedConfigKeys(String authType) {
        if (authType == null) {
            return Collections.emptySet();
        }
        Set<String> keys = CONFIG_KEYS.get(authType.trim());
        return keys != null ? keys : Collections.emptySet();
    }
}
