package com.opsflow.integration.oidc;

import java.util.Map;

/** 校验通过的 OIDC 身份：外部用户 ID（sub）、合并后的 claim（ID Token，打开 UserInfo 时再加上 UserInfo）、ID Token 原文（RP 登出用） */
public final class OidcIdentity {

    private final String subject;
    private final Map<String, Object> claims;
    private final String idToken;

    public OidcIdentity(String subject, Map<String, Object> claims, String idToken) {
        this.subject = subject;
        this.claims = claims;
        this.idToken = idToken;
    }

    public String getSubject() {
        return subject;
    }

    public Map<String, Object> getClaims() {
        return claims;
    }

    public String getIdToken() {
        return idToken;
    }

    /** claim 的文字值；没有或为空时为 null */
    public String claim(String name) {
        Object v = name != null ? claims.get(name) : null;
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    /** IdP 是否声明邮箱已验证（email_verified 为 true 或 "true"） */
    public boolean isEmailVerified() {
        Object v = claims.get("email_verified");
        return Boolean.TRUE.equals(v) || "true".equalsIgnoreCase(String.valueOf(v));
    }
}
