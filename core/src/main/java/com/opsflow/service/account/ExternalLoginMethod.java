package com.opsflow.service.account;

/**
 * 一种外部登录方式的描述，自动建号、资料同步和登录流程共用：
 * <ul>
 *   <li>{@code identityProvider}：外部身份表 user_external_identity.provider 的值，如 {@code oidc:keycloak}、{@code wechatwork}；</li>
 *   <li>{@code source}：新建账号的来源 user.source，如 {@code oidc}、{@code wechatwork}；企业版三家与 identityProvider 相同；</li>
 *   <li>{@code displayName}：给人看的名称，用于日志和提示，如「企业微信」「公司统一登录」；</li>
 *   <li>{@code auditAction} / {@code callbackPath}：首次登录自动建号写审计时的动作名（要在审计文案里登记）和请求路径。</li>
 * </ul>
 * 不可变，{@link #auditAction}、{@link #callbackPath} 返回新对象。
 */
public final class ExternalLoginMethod {

    private final String identityProvider;
    private final String source;
    private final String displayName;
    private final String auditAction;
    private final String callbackPath;

    private ExternalLoginMethod(String identityProvider, String source, String displayName,
                                String auditAction, String callbackPath) {
        this.identityProvider = identityProvider;
        this.source = source;
        this.displayName = displayName;
        this.auditAction = auditAction;
        this.callbackPath = callbackPath;
    }

    public static ExternalLoginMethod of(String identityProvider, String source, String displayName) {
        return new ExternalLoginMethod(identityProvider, source, displayName,
                displayName + "首次登录自动建号", "/api/auth/" + identityProvider + "/callback");
    }

    public ExternalLoginMethod auditAction(String action) {
        return new ExternalLoginMethod(identityProvider, source, displayName, action, callbackPath);
    }

    public ExternalLoginMethod callbackPath(String path) {
        return new ExternalLoginMethod(identityProvider, source, displayName, auditAction, path);
    }

    public String getIdentityProvider() {
        return identityProvider;
    }

    public String getSource() {
        return source;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getAuditAction() {
        return auditAction;
    }

    public String getCallbackPath() {
        return callbackPath;
    }
}
