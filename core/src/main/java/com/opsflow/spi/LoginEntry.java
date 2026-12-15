package com.opsflow.spi;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 登录页的一个外部登录入口（OIDC 身份源、企业版的飞书 / 企业微信 / 钉钉等），由 {@link LoginEntryProvider} 提供。
 * <ul>
 *   <li>{@code id}：入口标识，也是 user_external_identity.provider（如 {@code oidc:keycloak}、{@code feishu}）；</li>
 *   <li>{@code type}：入口类型，如 {@code oidc}、{@code sso}，登录页可按它区分样式；</li>
 *   <li>{@code label} / {@code labelKey}：按钮文字，二选一：管理员填的显示名（纯文本）或多语言文案的 key；</li>
 *   <li>{@code loginUrl}：发起登录的站内地址；</li>
 *   <li>{@code order}：登录页顺序，越小越靠前；</li>
 *   <li>{@code bindable}：是否允许用户在个人设置里自助绑定到已有账号。</li>
 * </ul>
 */
public final class LoginEntry {

    private final String id;
    private final String type;
    private final String loginUrl;
    private final int order;
    private String label;
    private String labelKey;
    private boolean bindable;

    private LoginEntry(String id, String type, String loginUrl, int order) {
        this.id = id;
        this.type = type;
        this.loginUrl = loginUrl;
        this.order = order;
    }

    public static LoginEntry of(String id, String type, String loginUrl, int order) {
        return new LoginEntry(id, type, loginUrl, order);
    }

    public LoginEntry label(String text) {
        this.label = text;
        return this;
    }

    public LoginEntry labelKey(String key) {
        this.labelKey = key;
        return this;
    }

    public LoginEntry bindable(boolean value) {
        this.bindable = value;
        return this;
    }

    public String getId() {
        return id;
    }

    public String getType() {
        return type;
    }

    public String getLoginUrl() {
        return loginUrl;
    }

    public int getOrder() {
        return order;
    }

    public String getLabel() {
        return label;
    }

    public String getLabelKey() {
        return labelKey;
    }

    public boolean isBindable() {
        return bindable;
    }

    /** 给登录页的字段：{@code id, type, label 或 labelKey, loginUrl}；为空的文字字段不输出 */
    public Map<String, Object> toView() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("type", type);
        if (label != null) {
            m.put("label", label);
        }
        if (labelKey != null) {
            m.put("labelKey", labelKey);
        }
        m.put("loginUrl", loginUrl);
        return m;
    }
}
