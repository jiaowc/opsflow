package com.opsflow.service.account;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.util.PasswordHasher;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.model.User;
import com.opsflow.integration.ldap.LdapAuthException;
import com.opsflow.integration.ldap.LdapAuthenticator;
import com.opsflow.integration.ldap.LdapConfigService;
import com.opsflow.integration.ldap.LdapSettings;
import com.opsflow.integration.radius.RadiusAuthException;
import com.opsflow.integration.radius.RadiusAuthenticator;
import com.opsflow.integration.radius.RadiusConfigService;
import com.opsflow.integration.radius.RadiusLoginService;
import com.opsflow.integration.radius.RadiusSettings;
import com.opsflow.service.ExternalIdentityService;
import com.opsflow.spi.LoginEntry;
import com.opsflow.spi.LoginEntryProvider;
import com.opsflow.web.security.LoginAttemptGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 用户自助绑定外部登录方式（如 OIDC 身份源）：
 * 发起前要再输一次本平台密码（本地或 LDAP），5 分钟内走完外部登录即绑定到当前账号；
 * 只有声明了可自助绑定的入口能绑；解绑时至少保留一种能登录的方式。
 */
class ExternalIdentityBindingServiceTest {

    private final UserMapper userMapper = mock(UserMapper.class);
    private final ExternalIdentityService identities = mock(ExternalIdentityService.class);
    private final LdapConfigService ldapConfig = mock(LdapConfigService.class);
    private final LdapAuthenticator ldap = mock(LdapAuthenticator.class);
    private final LoginAttemptGuard guard = mock(LoginAttemptGuard.class);
    private final RadiusConfigService radiusConfig = mock(RadiusConfigService.class);
    private final RadiusAuthenticator radius = mock(RadiusAuthenticator.class);
    private final RadiusSettings radiusSettings = new RadiusSettings();
    private final ExternalIdentityBindingService service = new ExternalIdentityBindingService();
    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final MockHttpSession session = new MockHttpSession();
    private User alice;

    @BeforeEach
    void setUp() {
        LoginEntryProvider entries = () -> Arrays.asList(
                LoginEntry.of("oidc:kc", "oidc", "/api/auth/oidc/kc/login", 10).label("公司统一登录").bindable(true),
                LoginEntry.of("feishu", "sso", "/api/auth/feishu/login", 100).labelKey("login.sso.feishu"));
        ReflectionTestUtils.setField(service, "entryProviders", Collections.singletonList(entries));
        ReflectionTestUtils.setField(service, "userMapper", userMapper);
        ReflectionTestUtils.setField(service, "externalIdentityService", identities);
        ReflectionTestUtils.setField(service, "ldapConfigService", ldapConfig);
        ReflectionTestUtils.setField(service, "ldapAuthenticator", ldap);
        ReflectionTestUtils.setField(service, "loginAttemptGuard", guard);
        ReflectionTestUtils.setField(service, "clock", (java.util.function.LongSupplier) now::get);
        // RADIUS 用真实的登录服务（只换掉配置和认证器），和登录页走同一套判断
        RadiusLoginService radiusLogin = new RadiusLoginService();
        ReflectionTestUtils.setField(radiusLogin, "radiusConfigService", radiusConfig);
        ReflectionTestUtils.setField(radiusLogin, "radiusAuthenticator", radius);
        ReflectionTestUtils.setField(radiusLogin, "userMapper", userMapper);
        ReflectionTestUtils.setField(service, "radiusLoginService", radiusLogin);
        radiusSettings.setEnabled(true);
        when(radiusConfig.load()).thenReturn(radiusSettings);

        alice = new User();
        alice.setId(1L);
        alice.setUsername("alice");
        alice.setSource("local");
        alice.setStatus(1);
        alice.setPassword(PasswordHasher.hash("Secret#123"));
        when(userMapper.selectById(1L)).thenReturn(alice);
        when(identities.findProviders(anyLong())).thenReturn(Collections.emptyList());
        login();
    }

    private void login() {
        session.setAttribute("authenticated", true);
        session.setAttribute("userId", 1L);
        session.setAttribute("user", "alice");
    }

    // ---------- 列表 ----------

    @Test
    void 列表只含可自助绑定的入口_带是否已绑定() {
        when(identities.findProviders(1L)).thenReturn(Collections.singletonList("oidc:kc"));
        List<Map<String, Object>> list = service.list(1L);
        assertEquals(1, list.size());
        assertEquals("oidc:kc", list.get(0).get("provider"));
        assertEquals("公司统一登录", list.get(0).get("label"));
        assertEquals(true, list.get(0).get("bound"));
    }

    // ---------- 发起 ----------

    @Test
    void 发起_本地账号密码正确_记下待绑定并返回登录地址() {
        assertEquals("/api/auth/oidc/kc/login", service.start(session, "oidc:kc", "Secret#123"));
        assertTrue(service.hasIntent(session, "oidc:kc"));
        assertFalse(service.hasIntent(session, "oidc:other"));
        verify(guard).recordSuccess("alice");
    }

    @Test
    void 发起_密码错误计入登录失败_不记待绑定() {
        BusinessException e = assertThrows(BusinessException.class, () -> service.start(session, "oidc:kc", "wrong"));
        assertEquals("密码不正确", e.getMessage());
        verify(guard).recordFailure("alice");
        assertFalse(service.hasIntent(session, "oidc:kc"));
    }

    @Test
    void 发起_账号被锁定时拒绝() {
        when(guard.lockedSeconds("alice")).thenReturn(120L);
        BusinessException e = assertThrows(BusinessException.class, () -> service.start(session, "oidc:kc", "Secret#123"));
        assertTrue(e.getMessage().contains("2 分钟"), e.getMessage());
    }

    @Test
    void 发起_LDAP账号用LDAP校验密码() throws Exception {
        alice.setSource("ldap");
        LdapSettings settings = new LdapSettings();
        settings.setEnabled(true);
        when(ldapConfig.load()).thenReturn(settings);
        assertEquals("/api/auth/oidc/kc/login", service.start(session, "oidc:kc", "ldap-pass"));
        verify(ldap).authenticate(settings, "alice", "ldap-pass");
    }

    @Test
    void 发起_LDAP密码错误计入失败_LDAP不可用不计() throws Exception {
        alice.setSource("ldap");
        LdapSettings settings = new LdapSettings();
        settings.setEnabled(true);
        when(ldapConfig.load()).thenReturn(settings);
        when(ldap.authenticate(any(), anyString(), anyString()))
                .thenThrow(new LdapAuthException(LdapAuthException.Reason.BAD_CREDENTIALS, "bad"))
                .thenThrow(new LdapAuthException(LdapAuthException.Reason.UNAVAILABLE, "down"));
        assertEquals("密码不正确", assertThrows(BusinessException.class,
                () -> service.start(session, "oidc:kc", "x")).getMessage());
        assertEquals("LDAP 服务暂不可用，请稍后再试", assertThrows(BusinessException.class,
                () -> service.start(session, "oidc:kc", "x")).getMessage());
        verify(guard).recordFailure("alice");
    }

    @Test
    void 发起_没有本平台密码的账号不能自助绑定() {
        alice.setSource("oidc");
        BusinessException e = assertThrows(BusinessException.class, () -> service.start(session, "oidc:kc", "x"));
        assertEquals("该账号没有本平台密码，不能自助绑定，请联系管理员", e.getMessage());
    }

    @Test
    void 发起_不支持自助绑定的入口或未登录时拒绝() {
        assertEquals("该登录方式不支持自助绑定", assertThrows(BusinessException.class,
                () -> service.start(session, "feishu", "Secret#123")).getMessage());
        assertEquals("该登录方式不支持自助绑定", assertThrows(BusinessException.class,
                () -> service.start(session, "oidc:none", "Secret#123")).getMessage());
        assertEquals("未登录，请先登录", assertThrows(BusinessException.class,
                () -> service.start(new MockHttpSession(), "oidc:kc", "Secret#123")).getMessage());
    }

    @Test
    void 发起_密码为空不算一次尝试() {
        assertEquals("请输入当前密码", assertThrows(BusinessException.class,
                () -> service.start(session, "oidc:kc", " ")).getMessage());
        verify(guard, never()).recordFailure(anyString());
    }

    // ---------- 完成 ----------

    @Test
    void 完成_5分钟内回来_绑定到发起的账号_待绑定作废() {
        service.start(session, "oidc:kc", "Secret#123");
        now.addAndGet(ExternalIdentityBindingService.INTENT_TTL_MILLIS);
        assertEquals(ExternalIdentityBindingService.Outcome.BOUND, service.complete(session, "oidc:kc", "sub-1"));
        verify(identities).bind(1L, "oidc:kc", "sub-1");
        assertFalse(service.hasIntent(session, "oidc:kc"));
    }

    @Test
    void 完成_超时不绑定() {
        service.start(session, "oidc:kc", "Secret#123");
        now.addAndGet(ExternalIdentityBindingService.INTENT_TTL_MILLIS + 1);
        assertEquals(ExternalIdentityBindingService.Outcome.EXPIRED, service.complete(session, "oidc:kc", "sub-1"));
        verify(identities, never()).bind(anyLong(), anyString(), anyString());
    }

    @Test
    void 完成_没有待绑定或登录方式不同() {
        assertEquals(ExternalIdentityBindingService.Outcome.NO_INTENT, service.complete(session, "oidc:kc", "sub-1"));
        service.start(session, "oidc:kc", "Secret#123");
        assertEquals(ExternalIdentityBindingService.Outcome.NO_INTENT, service.complete(session, "oidc:other", "sub-1"));
    }

    @Test
    void 完成_会话已换成别的账号时不绑定() {
        service.start(session, "oidc:kc", "Secret#123");
        session.setAttribute("userId", 2L);
        assertEquals(ExternalIdentityBindingService.Outcome.NO_INTENT, service.complete(session, "oidc:kc", "sub-1"));
        verify(identities, never()).bind(anyLong(), anyString(), anyString());
    }

    @Test
    void 完成_外部账号已绑定到其他用户() {
        service.start(session, "oidc:kc", "Secret#123");
        doThrow(new BusinessException("该外部用户 ID 已对应到其他用户：sub-1")).when(identities).bind(1L, "oidc:kc", "sub-1");
        assertEquals(ExternalIdentityBindingService.Outcome.TAKEN, service.complete(session, "oidc:kc", "sub-1"));
    }

    // ---------- 解绑 ----------

    @Test
    void 解绑_本地账号可以解绑() {
        when(identities.findProviders(1L)).thenReturn(Collections.singletonList("oidc:kc"));
        service.unbind(session, "oidc:kc");
        verify(identities).bind(eq(1L), eq("oidc:kc"), isNull());
    }

    @Test
    void 解绑_外部来源账号只剩这一种登录方式时拒绝() {
        alice.setSource("oidc");
        when(identities.findProviders(1L)).thenReturn(Collections.singletonList("oidc:kc"));
        BusinessException e = assertThrows(BusinessException.class, () -> service.unbind(session, "oidc:kc"));
        assertEquals("至少要保留一种能登录的方式", e.getMessage());
        verify(identities, never()).bind(anyLong(), anyString(), isNull());
    }

    @Test
    void 解绑_外部来源账号还有别的登录方式时可以解绑() {
        alice.setSource("oidc");
        when(identities.findProviders(1L)).thenReturn(Arrays.asList("oidc:kc", "oidc:azure"));
        service.unbind(session, "oidc:kc");
        verify(identities).bind(eq(1L), eq("oidc:kc"), isNull());
    }

    @Test
    void 解绑_不支持自助绑定的入口拒绝() {
        assertEquals("该登录方式不支持自助绑定", assertThrows(BusinessException.class,
                () -> service.unbind(session, "feishu")).getMessage());
    }

    // ---------- RADIUS 来源的账号 ----------

    @Test
    void 发起_RADIUS账号用RADIUS校验密码_通过后记下待绑定() throws Exception {
        alice.setSource("radius");
        assertEquals("/api/auth/oidc/kc/login", service.start(session, "oidc:kc", "radius-pass"));
        verify(radius).authenticate(radiusSettings, "alice", "radius-pass");
        verify(guard).recordSuccess("alice");
        assertTrue(service.hasIntent(session, "oidc:kc"));
    }

    @Test
    void 发起_RADIUS密码错误计入失败_服务器不可用不计() throws Exception {
        alice.setSource("radius");
        when(radius.authenticate(any(), anyString(), anyString()))
                .thenThrow(new RadiusAuthException(RadiusAuthException.Reason.BAD_CREDENTIALS, "reject"))
                .thenThrow(new RadiusAuthException(RadiusAuthException.Reason.UNAVAILABLE, "timeout"));
        assertEquals("密码不正确", assertThrows(BusinessException.class,
                () -> service.start(session, "oidc:kc", "x")).getMessage());
        assertEquals("RADIUS 服务暂不可用，请稍后再试", assertThrows(BusinessException.class,
                () -> service.start(session, "oidc:kc", "x")).getMessage());
        verify(guard).recordFailure("alice");
        assertFalse(service.hasIntent(session, "oidc:kc"));
    }

    @Test
    void 发起_RADIUS账号也遵守锁定() throws Exception {
        alice.setSource("radius");
        when(guard.lockedSeconds("alice")).thenReturn(61L);
        assertTrue(assertThrows(BusinessException.class,
                () -> service.start(session, "oidc:kc", "x")).getMessage().contains("2 分钟"));
        verify(radius, never()).authenticate(any(), anyString(), anyString());
    }

    @Test
    void 发起_RADIUS已关闭时说明不能验证密码() throws Exception {
        alice.setSource("radius");
        radiusSettings.setEnabled(false);
        assertEquals("RADIUS 登录已关闭，不能验证当前密码，请联系管理员",
                assertThrows(BusinessException.class, () -> service.start(session, "oidc:kc", "x")).getMessage());
        verify(radius, never()).authenticate(any(), anyString(), anyString());
    }

    @Test
    void 解绑_RADIUS已启用时RADIUS账号按有密码处理_可以解绑最后一种外部登录方式() {
        alice.setSource("radius");
        when(identities.findProviders(1L)).thenReturn(Collections.singletonList("oidc:kc"));
        service.unbind(session, "oidc:kc");
        verify(identities).bind(eq(1L), eq("oidc:kc"), isNull());
    }

    @Test
    void 解绑_RADIUS已关闭时RADIUS账号按无密码处理_要保留一种并说明原因() {
        alice.setSource("radius");
        radiusSettings.setEnabled(false);
        when(identities.findProviders(1L)).thenReturn(Collections.singletonList("oidc:kc"));
        assertEquals("RADIUS 登录已关闭，这个账号现在只能用外部登录方式登录，至少要保留一种",
                assertThrows(BusinessException.class, () -> service.unbind(session, "oidc:kc")).getMessage());
        verify(identities, never()).bind(anyLong(), anyString(), isNull());
        when(identities.findProviders(1L)).thenReturn(Arrays.asList("oidc:kc", "oidc:azure"));
        service.unbind(session, "oidc:kc");
        verify(identities).bind(eq(1L), eq("oidc:kc"), isNull());
    }
}
