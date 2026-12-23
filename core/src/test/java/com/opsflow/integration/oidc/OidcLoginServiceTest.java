package com.opsflow.integration.oidc;

import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.model.AuditLog;
import com.opsflow.dao.model.User;
import com.opsflow.service.AuditLogService;
import com.opsflow.service.ExternalIdentityService;
import com.opsflow.service.PermissionService;
import com.opsflow.service.TwoFactorService;
import com.opsflow.service.account.ExternalIdentityBindingService;
import com.opsflow.service.account.ExternalIdentityProvisioner;
import com.opsflow.service.account.ExternalLoginMethod;
import com.opsflow.service.account.ExternalProfile;
import com.opsflow.web.security.ExternalLoginSupport;
import com.opsflow.web.security.LoginSessionBinder;
import com.opsflow.web.security.SessionAccountChecker;
import com.opsflow.web.security.SessionPermissionResolver;
import com.opsflow.web.security.TwoFactorLoginGate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * OIDC 登录流程：发起（state、nonce、PKCE 存进会话）→ 回调（state、超时、IdP 报错、换令牌）→
 * 自助绑定 / 按邮箱关联 / 首次登录建号 / 资料同步 → 两步验证 → 登录；退出时按配置给出 RP 登出地址。
 */
class OidcLoginServiceTest {

    private final OidcProviderService providers = mock(OidcProviderService.class);
    private final OidcClient client = mock(OidcClient.class);
    private final ExternalIdentityService identities = mock(ExternalIdentityService.class);
    private final ExternalIdentityProvisioner provisioner = mock(ExternalIdentityProvisioner.class);
    private final ExternalIdentityBindingService binding = mock(ExternalIdentityBindingService.class);
    private final UserMapper userMapper = mock(UserMapper.class);
    private final PermissionService permissions = mock(PermissionService.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final OidcLoginService service = new OidcLoginService();
    private final MockHttpSession session = new MockHttpSession();
    private final AtomicLong now = new AtomicLong(1_000_000L);
    private OidcSettings settings;
    private User alice;

    @BeforeEach
    void setUp() throws Exception {
        LoginSessionBinder binder = new LoginSessionBinder();
        ReflectionTestUtils.setField(binder, "sessionPermissionResolver", mock(SessionPermissionResolver.class));
        SessionAccountChecker checker = new SessionAccountChecker();
        ReflectionTestUtils.setField(checker, "userMapper", userMapper);
        ReflectionTestUtils.setField(binder, "sessionAccountChecker", checker);
        TwoFactorService twoFactor = mock(TwoFactorService.class);
        when(twoFactor.policy()).thenReturn(TwoFactorService.Policy.OFF);
        TwoFactorLoginGate gate = new TwoFactorLoginGate();
        ReflectionTestUtils.setField(gate, "permissionService", permissions);
        ReflectionTestUtils.setField(gate, "loginSessionBinder", binder);
        ReflectionTestUtils.setField(gate, "twoFactorService", twoFactor);
        ExternalLoginSupport loginSupport = new ExternalLoginSupport();
        ReflectionTestUtils.setField(loginSupport, "externalIdentityService", identities);
        ReflectionTestUtils.setField(loginSupport, "userMapper", userMapper);
        ReflectionTestUtils.setField(loginSupport, "twoFactorLoginGate", gate);

        ReflectionTestUtils.setField(service, "providerService", providers);
        ReflectionTestUtils.setField(service, "oidcClient", client);
        ReflectionTestUtils.setField(service, "externalLoginSupport", loginSupport);
        ReflectionTestUtils.setField(service, "provisioner", provisioner);
        ReflectionTestUtils.setField(service, "externalIdentityService", identities);
        ReflectionTestUtils.setField(service, "bindingService", binding);
        ReflectionTestUtils.setField(service, "userMapper", userMapper);
        ReflectionTestUtils.setField(service, "permissionService", permissions);
        ReflectionTestUtils.setField(service, "auditLogService", audit);
        ReflectionTestUtils.setField(service, "stateTtlSeconds", 300);
        ReflectionTestUtils.setField(service, "clock", (java.util.function.LongSupplier) now::get);

        settings = new OidcSettings();
        settings.setCode("kc");
        settings.setName("公司统一登录");
        settings.setEnabled(true);
        settings.setIssuer("https://sso.example.com/realms/corp");
        settings.setClientId("opsflow");
        settings.setClientSecret("s3cret");
        settings.setRedirectUri("https://opsflow.example.com/api/auth/oidc/kc/callback");
        when(providers.findByCode("kc")).thenReturn(settings);
        when(client.authorizationUrl(any(), anyString(), anyString(), anyString()))
                .thenAnswer(inv -> URI.create("https://sso.example.com/auth?state=" + inv.getArgument(1)));
        when(identities.findUserId(anyString(), anyString())).thenReturn(null);
        when(permissions.listRoleCodesByUserId(anyLong())).thenReturn(Collections.singletonList("DEV"));

        alice = user(1L, "alice", "oidc");
        when(userMapper.selectById(1L)).thenReturn(alice);
    }

    private static User user(Long id, String username, String source) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        u.setSource(source);
        u.setStatus(1);
        return u;
    }

    private MockHttpServletRequest request() {
        MockHttpServletRequest r = new MockHttpServletRequest();
        r.setSession(session);
        return r;
    }

    private String start() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        service.startLogin("kc", request(), response);
        String url = response.getRedirectedUrl();
        return url.substring(url.indexOf("state=") + 6);
    }

    private MockHttpServletResponse callback(String code, String state) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        service.callback("kc", code, state, null, null, request(), response);
        return response;
    }

    private static String error(MockHttpServletResponse response) throws Exception {
        String url = response.getRedirectedUrl();
        assertTrue(url != null && url.startsWith(ExternalLoginSupport.ERROR_REDIRECT_PREFIX), url);
        return URLDecoder.decode(url.substring(ExternalLoginSupport.ERROR_REDIRECT_PREFIX.length()), StandardCharsets.UTF_8.name());
    }

    private OidcIdentity identity(String sub, Map<String, Object> extra) {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", sub);
        claims.put("preferred_username", "alice");
        claims.put("name", "Alice");
        claims.put("email", "alice@example.com");
        claims.put("email_verified", true);
        claims.putAll(extra);
        return new OidcIdentity(sub, claims, "id.token." + sub);
    }

    // ---------- 发起 ----------

    @Test
    void 发起_state_nonce_PKCE存进会话_跳到授权地址() throws Exception {
        String state = start();
        assertEquals(state, session.getAttribute("SSO_STATE_oidc:kc"));
        ArgumentCaptor<String> nonce = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> verifier = ArgumentCaptor.forClass(String.class);
        verify(client).authorizationUrl(eq(settings), eq(state), nonce.capture(), verifier.capture());
        assertEquals(nonce.getValue(), session.getAttribute("OIDC_NONCE_oidc:kc"));
        assertEquals(verifier.getValue(), session.getAttribute("OIDC_VERIFIER_oidc:kc"));
        assertTrue(verifier.getValue().length() >= 43, verifier.getValue());
    }

    @Test
    void 发起_身份源不存在_停用或配置不完整() throws Exception {
        settings.setEnabled(false);
        MockHttpServletResponse r1 = new MockHttpServletResponse();
        service.startLogin("kc", request(), r1);
        assertEquals("该 OIDC 登录方式未启用或配置不完整，请联系管理员", error(r1));
        MockHttpServletResponse r2 = new MockHttpServletResponse();
        service.startLogin("none", request(), r2);
        assertEquals("该 OIDC 登录方式未启用或配置不完整，请联系管理员", error(r2));
    }

    @Test
    void 发起_IdP连不上时提示() throws Exception {
        when(client.authorizationUrl(any(), anyString(), anyString(), anyString()))
                .thenThrow(new OidcException("读取发现文档失败：Connection refused"));
        MockHttpServletResponse r = new MockHttpServletResponse();
        service.startLogin("kc", request(), r);
        assertEquals("OIDC 登录失败：读取发现文档失败：Connection refused", error(r));
    }

    // ---------- 回调的前置校验 ----------

    @Test
    void 回调_state不对() throws Exception {
        start();
        assertEquals("登录状态校验失败，请重试", error(callback("c", "forged")));
        verify(client, never()).exchange(any(), anyString(), anyString(), anyString());
    }

    @Test
    void 回调_超过5分钟() throws Exception {
        String state = start();
        now.addAndGet(300_001);
        assertEquals("登录已超时，请重试", error(callback("c", state)));
    }

    @Test
    void 回调_IdP返回错误_没有授权码() throws Exception {
        String state = start();
        MockHttpServletResponse r = new MockHttpServletResponse();
        service.callback("kc", null, state, "access_denied", "User cancelled", request(), r);
        assertEquals("身份提供方拒绝了登录：access_denied（User cancelled）", error(r));
        assertEquals("未收到授权码", error(callback(null, start())));
    }

    @Test
    void 回调_换令牌失败() throws Exception {
        String state = start();
        when(client.exchange(any(), anyString(), anyString(), anyString())).thenThrow(new OidcException("ID Token 签名无效"));
        assertEquals("OIDC 登录失败：ID Token 签名无效", error(callback("c", state)));
    }

    @Test
    void 回调_用会话里的verifier和nonce换令牌() throws Exception {
        String state = start();
        when(client.exchange(any(), anyString(), anyString(), anyString())).thenReturn(identity("sub-1", Collections.emptyMap()));
        when(identities.findUserId("oidc:kc", "sub-1")).thenReturn(1L);
        String verifier = (String) session.getAttribute("OIDC_VERIFIER_oidc:kc");
        String nonce = (String) session.getAttribute("OIDC_NONCE_oidc:kc");
        callback("c", state);
        verify(client).exchange(settings, "c", verifier, nonce);
    }

    // ---------- 登录 ----------

    @Test
    void 已绑定的账号直接登录_记下ID_Token供RP登出() throws Exception {
        String state = start();
        when(client.exchange(any(), anyString(), anyString(), anyString())).thenReturn(identity("sub-1", Collections.emptyMap()));
        when(identities.findUserId("oidc:kc", "sub-1")).thenReturn(1L);
        MockHttpServletRequest request = request();
        MockHttpServletResponse response = new MockHttpServletResponse();
        service.callback("kc", "c", state, null, null, request, response);
        assertEquals("/statistics", response.getRedirectedUrl());
        assertEquals(1L, request.getSession().getAttribute("userId"));
        assertEquals("id.token.sub-1", request.getSession().getAttribute("OIDC_ID_TOKEN"));
        assertEquals("kc", request.getSession().getAttribute("OIDC_PROVIDER_CODE"));
        assertNull(request.getSession().getAttribute("OIDC_VERIFIER_oidc:kc"));
    }

    @Test
    void 没绑定且不自动建号_提示去个人设置绑定() throws Exception {
        String state = start();
        when(client.exchange(any(), anyString(), anyString(), anyString())).thenReturn(identity("sub-x", Collections.emptyMap()));
        assertEquals("该账号（alice）尚未对应到本地用户。请先用账号密码登录，在右上角「登录方式」里绑定，或联系管理员",
                error(callback("c", state)));
        verify(provisioner, never()).provision(any(), anyString(), any(), anyString());
    }

    @Test
    void 自动建号_用claim映射出的资料_默认角色() throws Exception {
        settings.setAutoCreateUser(true);
        settings.setAutoCreateRole("DEVELOPER");
        settings.setUsernameClaim("preferred_username");
        String state = start();
        when(client.exchange(any(), anyString(), anyString(), anyString())).thenReturn(identity("sub-new", Collections.emptyMap()));
        User created = user(9L, "alice", "oidc");
        when(userMapper.selectById(9L)).thenReturn(created);
        ArgumentCaptor<ExternalProfile> profile = ArgumentCaptor.forClass(ExternalProfile.class);
        ArgumentCaptor<ExternalLoginMethod> method = ArgumentCaptor.forClass(ExternalLoginMethod.class);
        when(provisioner.provision(method.capture(), eq("sub-new"), profile.capture(), eq("DEVELOPER"))).thenReturn(created);
        MockHttpServletRequest request = request();
        MockHttpServletResponse response = new MockHttpServletResponse();
        service.callback("kc", "c", state, null, null, request, response);
        assertEquals("/statistics", response.getRedirectedUrl());
        assertEquals("alice", profile.getValue().getUsername());
        assertEquals("Alice", profile.getValue().getName());
        assertEquals("alice@example.com", profile.getValue().getEmail());
        assertEquals("oidc:kc", method.getValue().getIdentityProvider());
        assertEquals("oidc", method.getValue().getSource());
        assertEquals("OIDC 首次登录自动建号", method.getValue().getAuditAction());
        assertEquals("/api/auth/oidc/kc/callback", method.getValue().getCallbackPath());
    }

    @Test
    void 自定义claim名() throws Exception {
        settings.setAutoCreateUser(true);
        settings.setUsernameClaim("upn");
        settings.setNameClaim("display");
        settings.setEmailClaim("mail");
        String state = start();
        Map<String, Object> extra = new HashMap<>();
        extra.put("upn", "bob@corp");
        extra.put("display", "Bob");
        extra.put("mail", "bob@corp.com");
        when(client.exchange(any(), anyString(), anyString(), anyString())).thenReturn(identity("sub-b", extra));
        ArgumentCaptor<ExternalProfile> profile = ArgumentCaptor.forClass(ExternalProfile.class);
        when(provisioner.provision(any(), eq("sub-b"), profile.capture(), anyString())).thenReturn(null);
        callback("c", state);
        assertEquals("bob@corp", profile.getValue().getUsername());
        assertEquals("Bob", profile.getValue().getName());
        assertEquals("bob@corp.com", profile.getValue().getEmail());
    }

    @Test
    void 用户名claim取不到时用邮箱前缀() throws Exception {
        settings.setAutoCreateUser(true);
        String state = start();
        OidcIdentity id = identity("sub-c", Collections.emptyMap());
        id.getClaims().remove("preferred_username");
        id.getClaims().put("email", "carol.w@example.com");
        when(client.exchange(any(), anyString(), anyString(), anyString())).thenReturn(id);
        ArgumentCaptor<ExternalProfile> profile = ArgumentCaptor.forClass(ExternalProfile.class);
        when(provisioner.provision(any(), eq("sub-c"), profile.capture(), anyString())).thenReturn(null);
        callback("c", state);
        assertEquals("carol.w", profile.getValue().getUsername());
    }

    @Test
    void 已绑定的OIDC来源账号每次登录同步资料() throws Exception {
        String state = start();
        when(client.exchange(any(), anyString(), anyString(), anyString())).thenReturn(identity("sub-1", Collections.emptyMap()));
        when(identities.findUserId("oidc:kc", "sub-1")).thenReturn(1L);
        callback("c", state);
        verify(provisioner).syncProfile(any(ExternalLoginMethod.class), eq(alice), any(ExternalProfile.class));
    }

    // ---------- 按邮箱关联 ----------

    private void emailCandidates(User... users) {
        when(userMapper.selectList(any())).thenReturn(Arrays.asList(users));
    }

    @Test
    void 按邮箱关联_邮箱已验证且恰好一个账号时关联并登录_记审计() throws Exception {
        settings.setLinkByEmail(true);
        String state = start();
        when(client.exchange(any(), anyString(), anyString(), anyString())).thenReturn(identity("sub-e", Collections.emptyMap()));
        User local = user(5L, "alice.local", "local");
        local.setEmail("Alice@Example.com");
        emailCandidates(local);
        when(userMapper.selectById(5L)).thenReturn(local);
        when(identities.findUserId("oidc:kc", "sub-e")).thenReturn(null, 5L);
        MockHttpServletResponse r = callback("c", state);
        assertEquals("/statistics", r.getRedirectedUrl());
        verify(identities).bind(5L, "oidc:kc", "sub-e");
        ArgumentCaptor<AuditLog> log = ArgumentCaptor.forClass(AuditLog.class);
        verify(audit).record(log.capture());
        assertEquals("OIDC 按邮箱关联账号", log.getValue().getAction());
    }

    @Test
    void 按邮箱关联_没打开_邮箱未验证_多个同邮箱_管理员_已绑过别的都不关联() throws Exception {
        User local = user(5L, "alice.local", "local");
        local.setEmail("alice@example.com");
        Map<String, Object> unverified = new HashMap<>();
        unverified.put("email_verified", false);
        User admin = user(6L, "root", "local");
        admin.setEmail("alice@example.com");

        // 没打开
        emailCandidates(local);
        assertLinkRefused(Collections.emptyMap());
        settings.setLinkByEmail(true);
        // 邮箱未验证
        assertLinkRefused(unverified);
        // 多个同邮箱账号
        User other = user(7L, "alice2", "local");
        other.setEmail("ALICE@example.com");
        emailCandidates(local, other);
        assertLinkRefused(Collections.emptyMap());
        // 管理员
        emailCandidates(admin);
        when(permissions.listRoleCodesByUserId(6L)).thenReturn(Collections.singletonList("ADMIN"));
        assertLinkRefused(Collections.emptyMap());
        // 已经绑过这个身份源的另一个外部账号
        emailCandidates(local);
        when(identities.findSubject(5L, "oidc:kc")).thenReturn("sub-old");
        assertLinkRefused(Collections.emptyMap());
    }

    private void assertLinkRefused(Map<String, Object> extra) throws Exception {
        String state = start();
        when(client.exchange(any(), anyString(), anyString(), anyString())).thenReturn(identity("sub-e", extra));
        assertTrue(error(callback("c", state)).contains("尚未对应到本地用户"));
        verify(identities, never()).bind(anyLong(), eq("oidc:kc"), anyString());
    }

    // ---------- 自助绑定 ----------

    @Test
    void 有待绑定时完成绑定而不是登录_回到控制台并带上结果() throws Exception {
        String state = start();
        when(client.exchange(any(), anyString(), anyString(), anyString())).thenReturn(identity("sub-1", Collections.emptyMap()));
        when(binding.hasIntent(session, "oidc:kc")).thenReturn(true);
        when(binding.complete(session, "oidc:kc", "sub-1")).thenReturn(ExternalIdentityBindingService.Outcome.BOUND);
        assertEquals("/statistics?identity_bind=bound", callback("c", state).getRedirectedUrl());
        when(binding.complete(session, "oidc:kc", "sub-1")).thenReturn(ExternalIdentityBindingService.Outcome.TAKEN);
        assertEquals("/statistics?identity_bind=taken", callback("c", start()).getRedirectedUrl());
        verify(provisioner, never()).provision(any(), anyString(), any(), anyString());
    }

    // ---------- RP 登出 ----------

    @Test
    void RP登出地址_按会话里的身份源和ID_Token() throws Exception {
        session.setAttribute("OIDC_PROVIDER_CODE", "kc");
        session.setAttribute("OIDC_ID_TOKEN", "id.token.sub-1");
        when(client.endSessionUrl(settings, "id.token.sub-1")).thenReturn("https://sso.example.com/logout?x=1");
        assertEquals("https://sso.example.com/logout?x=1", service.rpLogoutUrl(session));
    }

    @Test
    void RP登出地址_不是OIDC登录或身份源已删除时为null() throws Exception {
        assertNull(service.rpLogoutUrl(session));
        assertNull(service.rpLogoutUrl(null));
        session.setAttribute("OIDC_PROVIDER_CODE", "gone");
        session.setAttribute("OIDC_ID_TOKEN", "t");
        assertNull(service.rpLogoutUrl(session));
        verify(client, never()).endSessionUrl(any(), isNull());
    }
}
