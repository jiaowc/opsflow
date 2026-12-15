package com.opsflow.service.account;

/**
 * 外部身份提供方（OIDC 身份源、企业版的飞书 / 企业微信 / 钉钉等）给出的成员资料：用户名（可选）、姓名、邮箱、手机号，
 * 取不到的为 null。首次登录自动建号时带入本地账号，之后按 {@link ExternalIdentityProvisioner#syncProfile} 同步。
 */
public class ExternalProfile {

    private static final ExternalProfile EMPTY = new ExternalProfile(null, null, null);

    private final String username;
    private final String name;
    private final String email;
    private final String mobile;

    public ExternalProfile(String name, String email, String mobile) {
        this(null, name, email, mobile);
    }

    /**
     * @param username 建号时优先用的用户名（如 OIDC 的 preferred_username），没有时按姓名 → 邮箱前缀 → 外部 ID 取名
     */
    public ExternalProfile(String username, String name, String email, String mobile) {
        this.username = blankToNull(username);
        this.name = blankToNull(name);
        this.email = blankToNull(email);
        this.mobile = blankToNull(mobile);
    }

    /** 空资料（全部为 null），同一个实例 */
    public static ExternalProfile empty() {
        return EMPTY;
    }

    public String getUsername() {
        return username;
    }

    public String getName() {
        return name;
    }

    public String getEmail() {
        return email;
    }

    public String getMobile() {
        return mobile;
    }

    /** 第一个非空的值，都为空时为 null（如个人邮箱为空时用企业邮箱） */
    public static String firstNonBlank(String... values) {
        for (String v : values) {
            if (blankToNull(v) != null) {
                return v.trim();
            }
        }
        return null;
    }

    protected static String blankToNull(String s) {
        return s == null || s.trim().isEmpty() ? null : s.trim();
    }
}
