package com.opsflow.integration.oidc;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.model.AuditLog;
import com.opsflow.dao.model.User;
import com.opsflow.service.AuditLogService;
import com.opsflow.service.ExternalIdentityService;
import com.opsflow.service.PermissionService;
import com.opsflow.service.account.ExternalIdentityBindingService;
import com.opsflow.service.account.ExternalIdentityProvisioner;
import com.opsflow.service.account.ExternalLoginMethod;
import com.opsflow.service.account.ExternalProfile;
import com.opsflow.web.audit.AuditActionResolver;
import com.opsflow.web.security.ExternalLoginOptions;
import com.opsflow.web.security.ExternalLoginSupport;
import com.opsflow.web.security.ExternalProfileSync;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

/**
 * OIDC 登录流程（授权码 + PKCE）：
 * <ol>
 *   <li>发起：state、nonce、PKCE code_verifier 和发起时间放进会话（每个身份源一份），跳到授权地址；</li>
 *   <li>回调：先校验并作废 state，再看是否超时（{@code opsflow.auth.external.state-ttl-seconds}）、IdP 是否报错，
 *       然后换令牌、校验 ID Token；</li>
 *   <li>会话里有自助绑定的待绑定时，把 sub 绑到当前账号（回到控制台，带 {@code ?identity_bind=结果}），不登录；</li>
 *   <li>否则按 sub 找账号；对应不到时依次试「按邮箱关联」（身份源打开、IdP 声明邮箱已验证、恰好一个启用账号同邮箱、
 *       不是管理员、没绑过这个身份源）和「首次登录自动建号」；之后的禁用检查、资料同步、两步验证走
 *       {@link ExternalLoginSupport}；</li>
 *   <li>登录成功后记下 ID Token 和身份源，退出时按配置拼 RP 登出地址（{@link #rpLogoutUrl}）。</li>
 * </ol>
 */
@Slf4j
@Service
public class OidcLoginService {

    /** 审计动作名（审计页文案里要有对应的 audit.action.*；写成字面量，文案检查才认得出） */
    public static final String AUDIT_ACTION_AUTO_CREATE = "OIDC 首次登录自动建号";
    public static final String AUDIT_ACTION_LINK_BY_EMAIL = "OIDC 按邮箱关联账号";

    public static final String SOURCE = "oidc";
    static final String ATTR_NONCE = "OIDC_NONCE_";
    static final String ATTR_VERIFIER = "OIDC_VERIFIER_";
    static final String ATTR_STARTED_AT = "OIDC_STARTED_AT_";
    public static final String ATTR_ID_TOKEN = "OIDC_ID_TOKEN";
    public static final String ATTR_PROVIDER_CODE = "OIDC_PROVIDER_CODE";
    static final String BIND_RESULT_REDIRECT = ExternalLoginSupport.HOME_REDIRECT + "?identity_bind=";

    @Autowired
    private OidcProviderService providerService;

    @Autowired
    private OidcClient oidcClient;

    @Autowired
    private ExternalLoginSupport externalLoginSupport;

    @Autowired
    private ExternalIdentityProvisioner provisioner;

    @Autowired
    private ExternalIdentityService externalIdentityService;

    @Autowired
    private ExternalIdentityBindingService bindingService;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private PermissionService permissionService;

    @Autowired
    private AuditLogService auditLogService;

    @Value("${opsflow.auth.external.state-ttl-seconds:300}")
    private int stateTtlSeconds = 300;

    /** 测试里替换成固定时间 */
    private LongSupplier clock = System::currentTimeMillis;

    /** 发起登录（也用于自助绑定：绑定接口返回的就是这个地址） */
    public void startLogin(String code, HttpServletRequest request, HttpServletResponse response) throws IOException {
        OidcSettings s = providerService.findByCode(code);
        if (s == null || !s.isReady()) {
            externalLoginSupport.redirectError(response, "该 OIDC 登录方式未启用或配置不完整，请联系管理员");
            return;
        }
        HttpSession session = request.getSession(true);
        String provider = s.identityProvider();
        String state = externalLoginSupport.newState(session, provider);
        String nonce = UUID.randomUUID().toString().replace("-", "");
        String verifier = OidcClient.newCodeVerifier();
        String url;
        try {
            url = oidcClient.authorizationUrl(s, state, nonce, verifier).toString();
        } catch (OidcException e) {
            log.warn("发起 OIDC 登录失败: code={}, {}", code, e.getMessage());
            externalLoginSupport.redirectError(response, "OIDC 登录失败：" + e.getMessage());
            return;
        }
        session.setAttribute(ATTR_NONCE + provider, nonce);
        session.setAttribute(ATTR_VERIFIER + provider, verifier);
        session.setAttribute(ATTR_STARTED_AT + provider, clock.getAsLong());
        response.sendRedirect(url);
    }

    /** 授权回调 */
    public void callback(String code, String authCode, String state, String error, String errorDescription,
                         HttpServletRequest request, HttpServletResponse response) throws IOException {
        OidcSettings s = providerService.findByCode(code);
        if (s == null || !s.isReady()) {
            externalLoginSupport.redirectError(response, "该 OIDC 登录方式未启用或配置不完整，请联系管理员");
            return;
        }
        String provider = s.identityProvider();
        HttpSession session = request.getSession(true);
        boolean stateOk = externalLoginSupport.checkState(session, provider, state);
        String nonce = (String) session.getAttribute(ATTR_NONCE + provider);
        String verifier = (String) session.getAttribute(ATTR_VERIFIER + provider);
        Object startedAt = session.getAttribute(ATTR_STARTED_AT + provider);
        session.removeAttribute(ATTR_NONCE + provider);
        session.removeAttribute(ATTR_VERIFIER + provider);
        session.removeAttribute(ATTR_STARTED_AT + provider);
        if (!stateOk) {
            externalLoginSupport.redirectError(response, "登录状态校验失败，请重试");
            return;
        }
        if (nonce == null || verifier == null || !(startedAt instanceof Long)
                || clock.getAsLong() - (Long) startedAt > stateTtlSeconds * 1000L) {
            externalLoginSupport.redirectError(response, "登录已超时，请重试");
            return;
        }
        if (StringUtils.hasText(error)) {
            externalLoginSupport.redirectError(response, "身份提供方拒绝了登录：" + error
                    + (StringUtils.hasText(errorDescription) ? "（" + errorDescription + "）" : ""));
            return;
        }
        if (!StringUtils.hasText(authCode)) {
            externalLoginSupport.redirectError(response, "未收到授权码");
            return;
        }
        OidcIdentity identity;
        try {
            identity = oidcClient.exchange(s, authCode, verifier, nonce);
        } catch (OidcException e) {
            log.warn("OIDC 登录失败: code={}, {}", code, e.getMessage());
            externalLoginSupport.redirectError(response, "OIDC 登录失败：" + e.getMessage());
            return;
        }
        String subject = identity.getSubject();

        if (bindingService.hasIntent(session, provider)) {
            ExternalIdentityBindingService.Outcome outcome = bindingService.complete(session, provider, subject);
            response.sendRedirect(BIND_RESULT_REDIRECT + outcome.name().toLowerCase(Locale.ROOT));
            return;
        }

        ExternalProfile profile = profile(s, identity);
        ExternalLoginMethod method = method(s);
        if (externalIdentityService.findUserId(provider, subject) == null && s.isLinkByEmail()) {
            linkByEmail(s, identity, subject);
        }
        ExternalLoginOptions options = new ExternalLoginOptions()
                .notBoundMessage("该账号（" + displayOf(identity, profile) + "）尚未对应到本地用户。"
                        + "请先用账号密码登录，在右上角「登录方式」里绑定，或联系管理员")
                .profileLoader(sub -> profile)
                .profileSync(new ExternalProfileSync() {
                    @Override
                    public boolean appliesTo(User user) {
                        return ExternalIdentityProvisioner.sourceMatches(SOURCE, user);
                    }

                    @Override
                    public void sync(User user, ExternalProfile p) {
                        provisioner.syncProfile(method, user, p);
                    }
                });
        if (s.isAutoCreateUser()) {
            options.provisioner(p -> provisioner.provision(method, subject, p, s.getAutoCreateRole()));
        }
        boolean done = externalLoginSupport.finishLogin(method, subject, options, request, response);
        // 已登录或在等两步验证第二步（第二步通过后会话里的属性照样在），记下 ID Token 供退出时 RP 登出
        HttpSession after = request.getSession(false);
        if (done && after != null) {
            after.setAttribute(ATTR_ID_TOKEN, identity.getIdToken());
            after.setAttribute(ATTR_PROVIDER_CODE, s.getCode());
        }
    }

    /** 退出时跳转的 IdP 登出地址：本次是 OIDC 登录、身份源打开了「同时退出身份提供方」且 IdP 有登出端点时才有 */
    public String rpLogoutUrl(HttpSession session) {
        if (session == null) {
            return null;
        }
        Object code = session.getAttribute(ATTR_PROVIDER_CODE);
        Object idToken = session.getAttribute(ATTR_ID_TOKEN);
        if (!(code instanceof String) || !(idToken instanceof String)) {
            return null;
        }
        OidcSettings s = providerService.findByCode((String) code);
        return s != null ? oidcClient.endSessionUrl(s, (String) idToken) : null;
    }

    static ExternalLoginMethod method(OidcSettings s) {
        return ExternalLoginMethod.of(s.identityProvider(), SOURCE, s.getName())
                .auditAction(AUDIT_ACTION_AUTO_CREATE)
                .callbackPath("/api/auth/oidc/" + s.getCode() + "/callback");
    }

    /** 按 claim 映射出资料；用户名 claim 取不到时用邮箱 @ 前面的部分 */
    static ExternalProfile profile(OidcSettings s, OidcIdentity identity) {
        String email = identity.claim(s.getEmailClaim());
        String username = identity.claim(s.getUsernameClaim());
        if (username == null && email != null && email.indexOf('@') > 0) {
            username = email.substring(0, email.indexOf('@'));
        }
        return new ExternalProfile(username, identity.claim(s.getNameClaim()), email, null);
    }

    private static String displayOf(OidcIdentity identity, ExternalProfile profile) {
        if (profile.getUsername() != null) {
            return profile.getUsername();
        }
        if (profile.getEmail() != null) {
            return profile.getEmail();
        }
        return identity.getSubject();
    }

    /**
     * 按邮箱关联已有账号：IdP 声明邮箱已验证，且恰好一个启用账号的邮箱相同（不区分大小写），
     * 该账号不是管理员、没有绑过这个身份源的其他外部账号。关联写审计。
     */
    private void linkByEmail(OidcSettings s, OidcIdentity identity, String subject) {
        String email = identity.claim(s.getEmailClaim());
        if (email == null || !identity.isEmailVerified()) {
            return;
        }
        List<User> same = userMapper.selectList(new QueryWrapper<User>().eq("email", email).eq("status", 1)).stream()
                .filter(u -> u.getEmail() != null && u.getEmail().trim().equalsIgnoreCase(email))
                .filter(u -> u.getStatus() == null || u.getStatus() == 1)
                .collect(Collectors.toList());
        if (same.size() != 1) {
            if (same.size() > 1) {
                log.info("OIDC 按邮箱关联跳过：邮箱 {} 对应多个账号", email);
            }
            return;
        }
        User user = same.get(0);
        List<String> roles = permissionService.listRoleCodesByUserId(user.getId());
        if (roles != null && roles.contains("ADMIN")) {
            log.info("OIDC 按邮箱关联跳过：账号 {} 是管理员，只能自助绑定", user.getUsername());
            return;
        }
        if (externalIdentityService.findSubject(user.getId(), s.identityProvider()) != null) {
            log.info("OIDC 按邮箱关联跳过：账号 {} 已绑定这个身份源的其他外部账号", user.getUsername());
            return;
        }
        try {
            externalIdentityService.bind(user.getId(), s.identityProvider(), subject);
        } catch (RuntimeException e) {
            log.warn("OIDC 按邮箱关联失败: user={}, {}", user.getUsername(), e.getMessage());
            return;
        }
        log.info("OIDC 按邮箱关联账号: provider={}, username={}", s.identityProvider(), user.getUsername());
        String path = "/api/auth/oidc/" + s.getCode() + "/callback";
        AuditLog entry = new AuditLog();
        entry.setUserId(user.getId());
        entry.setUsername(user.getUsername());
        entry.setModule(AuditActionResolver.moduleName(path));
        entry.setAction(AUDIT_ACTION_LINK_BY_EMAIL);
        entry.setHttpMethod("GET");
        entry.setPath(path);
        entry.setTargetId(String.valueOf(user.getId()));
        entry.setRequestSummary("username=" + user.getUsername() + ", provider=" + s.identityProvider());
        entry.setSuccess(1);
        entry.setStatusCode(302);
        entry.setCreateTime(LocalDateTime.now());
        auditLogService.record(entry);
    }
}
