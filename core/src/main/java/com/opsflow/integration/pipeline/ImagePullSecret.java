package com.opsflow.integration.pipeline;

import java.util.regex.Pattern;

/**
 * K8s 拉镜像用的 Secret 名（Deployment 的 imagePullSecrets，模版变量 ${imagePullSecret}）。
 * <p>
 * 环境可以单独指定；没指定时用 {@link #DEFAULT}，和内置 Deployment 模版原来写死的名字一致。
 * 这里只是名字，Secret 本身（仓库地址、账号、密码）要使用者自己在目标命名空间里创建，平台不保存也不下发。
 * </p>
 */
public final class ImagePullSecret {

    /** 没配置时的 Secret 名，和 1.x 内置模版写死的一致 */
    public static final String DEFAULT = "harbor-registry-secret";

    /** K8s 资源名（DNS-1123 subdomain）最长 253 */
    public static final int MAX_LENGTH = 253;

    /** DNS-1123 subdomain：小写字母、数字、- 和 .，首尾必须是字母或数字，每段（. 分隔）首尾也是 */
    private static final Pattern NAME = Pattern.compile(
            "[a-z0-9](?:[-a-z0-9]*[a-z0-9])?(?:\\.[a-z0-9](?:[-a-z0-9]*[a-z0-9])?)*");

    private ImagePullSecret() {
    }

    /** 实际使用的 Secret 名：环境配置的，留空为 {@link #DEFAULT} */
    public static String effective(String configured) {
        return configured != null && !configured.trim().isEmpty() ? configured.trim() : DEFAULT;
    }

    /** 是否符合 K8s 资源名规则 */
    public static boolean isValid(String name) {
        return name != null && name.length() <= MAX_LENGTH && NAME.matcher(name).matches();
    }

    /**
     * 规整用户填的 Secret 名：去掉首尾空白，留空返回 null（表示用 {@link #DEFAULT}）。
     *
     * @throws IllegalArgumentException 格式不对
     */
    public static String normalize(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String value = raw.trim();
        if (!isValid(value)) {
            throw new IllegalArgumentException("拉镜像 Secret 名格式不对：要符合 K8s 资源名规则——只能包含小写字母、数字、- 和 .，"
                    + "首尾必须是字母或数字，最长 " + MAX_LENGTH + " 个字符：" + value);
        }
        return value;
    }
}
