package com.opsflow.integration.oidc;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 一个 OIDC 身份源的配置（内存里的形态，Client Secret 已解密）。存库见 {@link OidcProviderService}：
 * id、code、name、enabled、sortOrder 是 login_provider 的列，其余放在 config JSON 里。
 */
@Data
public class OidcSettings {

    public static final String TYPE = "oidc";
    public static final String AUTH_BASIC = "client_secret_basic";
    public static final String AUTH_POST = "client_secret_post";
    public static final List<String> AUTH_METHODS = Collections.unmodifiableList(Arrays.asList(AUTH_BASIC, AUTH_POST));
    public static final String DEFAULT_ROLE = "VIEWER";

    /** 标识：小写字母、数字和 -，以字母或数字开头，最长 24（外部身份的登录方式为 oidc:<code>，最长 29） */
    static final Pattern CODE = Pattern.compile("^[a-z0-9][a-z0-9-]{0,23}$");
    static final int MAX_NAME = 64;

    private Long id;
    private String code;
    private String name;
    private boolean enabled;
    private int sortOrder;

    /** 身份提供方 */
    private String issuer;
    private boolean discovery = true;
    private String authorizationEndpoint;
    private String tokenEndpoint;
    private String jwksUri;
    private String userinfoEndpoint;
    private String endSessionEndpoint;

    /** 客户端 */
    private String clientId;
    private String clientSecret;
    private String clientAuthMethod = AUTH_BASIC;
    private String scopes = "openid profile email";
    private String redirectUri;

    /** 账号 */
    private String usernameClaim = "preferred_username";
    private String nameClaim = "name";
    private String emailClaim = "email";
    private boolean autoCreateUser;
    private String autoCreateRole = DEFAULT_ROLE;
    private boolean linkByEmail;

    /** 高级 */
    private boolean useUserInfo;
    private boolean allowHs256;
    private boolean skipTlsVerify;
    private boolean rpLogout;
    private String postLogoutRedirectUri;

    /** 外部身份表里的登录方式：oidc:<code> */
    public String identityProvider() {
        return TYPE + ":" + code;
    }

    /** 启用且配置完整，登录页才显示、才能发起登录 */
    @JsonIgnore
    public boolean isReady() {
        return enabled && validate() == null;
    }

    /** 校验，通过返回 null，否则返回给管理员看的原因。停用时只校验标识、显示名和已填地址的格式 */
    public String validate() {
        if (code == null || !CODE.matcher(code).matches()) {
            return "标识只能用小写字母、数字和 -，以字母或数字开头，最长 24 个字符";
        }
        if (!StringUtils.hasText(name)) {
            return "请填写显示名";
        }
        if (name.trim().length() > MAX_NAME) {
            return "显示名不能超过 " + MAX_NAME + " 个字符";
        }
        if (!AUTH_METHODS.contains(clientAuthMethod)) {
            return "客户端认证方式只支持 client_secret_basic、client_secret_post";
        }
        String[][] urls = {
                {"Issuer", issuer},
                {"回调地址", redirectUri},
                {"授权地址", authorizationEndpoint},
                {"令牌地址", tokenEndpoint},
                {"JWKS 地址", jwksUri},
                {"UserInfo 地址", userinfoEndpoint},
                {"登出地址", endSessionEndpoint},
                {"退出后回跳地址", postLogoutRedirectUri}};
        for (String[] u : urls) {
            if (StringUtils.hasText(u[1]) && !isHttpUrl(u[1])) {
                // 中英文之间留空格：「Issuer 必须是」「回调地址必须是」
                String label = u[0].matches(".*[A-Za-z]$") ? u[0] + " " : u[0];
                return label + "必须是 http:// 或 https:// 开头的完整地址";
            }
        }
        if (!enabled) {
            return null;
        }
        if (!StringUtils.hasText(issuer)) {
            return "请填写 Issuer";
        }
        if (!StringUtils.hasText(clientId)) {
            return "请填写 Client ID";
        }
        if (!StringUtils.hasText(clientSecret)) {
            return "请填写 Client Secret";
        }
        if (!StringUtils.hasText(redirectUri)) {
            return "请填写回调地址";
        }
        if (!discovery && (!StringUtils.hasText(authorizationEndpoint) || !StringUtils.hasText(tokenEndpoint)
                || !StringUtils.hasText(jwksUri))) {
            return "不使用发现文档时，要填写授权地址、令牌地址和 JWKS 地址";
        }
        return null;
    }

    static boolean isHttpUrl(String value) {
        String v = value.trim().toLowerCase();
        if (!(v.startsWith("http://") || v.startsWith("https://"))) {
            return false;
        }
        try {
            java.net.URI uri = new java.net.URI(value.trim());
            return uri.getHost() != null && !uri.getHost().isEmpty();
        } catch (java.net.URISyntaxException e) {
            return false;
        }
    }
}
