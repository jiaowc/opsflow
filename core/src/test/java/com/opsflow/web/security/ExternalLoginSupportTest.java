package com.opsflow.web.security;

import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.model.User;
import com.opsflow.service.ExternalIdentityService;
import com.opsflow.service.PermissionService;
import com.opsflow.service.TwoFactorService;
import com.opsflow.service.account.ExternalLoginMethod;
import com.opsflow.service.account.ExternalProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 外部登录（OIDC 以及企业版的飞书、企业微信、钉钉）共用的流程：state 防 CSRF、按外部身份找本地用户、
 * 首次登录自动建号、禁用检查、资料同步、按两步验证策略完成登录，失败回跳登录页。
 */
class ExternalLoginSupportTest {

    private static final ExternalLoginMethod METHOD = ExternalLoginMethod.of("oidc:kc", "oidc", "公司统一登录");

    private final UserMapper userMapper = mock(UserMapper.class);
    private final ExternalIdentityService identities = mock(ExternalIdentityService.class);
    private final TwoFactorService twoFactor = mock(TwoFactorService.class);
    private final ExternalLoginSupport support = new ExternalLoginSupport();
    private final MockHttpSession session = new MockHttpSession();
    private User alice;

    @BeforeEach
    void setUp() {
        PermissionService permissions = mock(PermissionService.class);
        when(permissions.listRoleCodesByUserId(anyLong())).thenReturn(Collections.singletonList("DEV"));
        LoginSessionBinder binder = new LoginSessionBinder();
        ReflectionTestUtils.setField(binder, "sessionPermissionResolver", mock(SessionPermissionResolver.class));
        SessionAccountChecker checker = new SessionAccountChecker();
        ReflectionTestUtils.setField(checker, "userMapper", userMapper);
        ReflectionTestUtils.setField(binder, "sessionAccountChecker", checker);
        when(twoFactor.policy()).thenReturn(TwoFactorService.Policy.OFF);
        TwoFactorLoginGate gate = new TwoFactorLoginGate();
        ReflectionTestUtils.setField(gate, "permissionService", permissions);
        ReflectionTestUtils.setField(gate, "loginSessionBinder", binder);
        ReflectionTestUtils.setField(gate, "twoFactorService", twoFactor);
        ReflectionTestUtils.setField(support, "externalIdentityService", identities);
        ReflectionTestUtils.setField(support, "userMapper", userMapper);
        ReflectionTestUtils.setField(support, "twoFactorLoginGate", gate);

        when(identities.findUserId(anyString(), anyString())).thenReturn(null);
        alice = new User();
        alice.setId(1L);
        alice.setUsername("alice");
        alice.setSource("oidc");
        alice.setStatus(1);
        when(userMapper.selectById(1L)).thenReturn(alice);
    }

    private MockHttpServletRequest request() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSession(session);
        return request;
    }

    private static String error(MockHttpServletResponse response) throws Exception {
        String url = response.getRedirectedUrl();
        assertTrue(url != null && url.startsWith(ExternalLoginSupport.ERROR_REDIRECT_PREFIX), url);
        return URLDecoder.decode(url.substring(ExternalLoginSupport.ERROR_REDIRECT_PREFIX.length()), StandardCharsets.UTF_8.name());
    }

    private MockHttpServletResponse finish(String subject, ExternalLoginOptions options) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        support.finishLogin(METHOD, subject, options, request(), response);
        return response;
    }

    private static ExternalLoginOptions notBound() {
        return new ExternalLoginOptions().notBoundMessage("尚未绑定，请先绑定");
    }

    // ---------- state ----------

    @Test
    void state_按登录方式分开存_校验后作废() {
        String state = support.newState(session, "oidc:kc");
        assertEquals(state, session.getAttribute("SSO_STATE_oidc:kc"));
        assertFalse(support.checkState(session, "oidc:other", state));
        // 校验别的登录方式不影响本方式的 state
        assertTrue(support.checkState(session, "oidc:kc", state));
    }

    @Test
    void state_只能用一次_伪造或为空都不通过() {
        String state = support.newState(session, "oidc:kc");
        assertFalse(support.checkState(session, "oidc:kc", "forged"));
        // 校验失败也作废，伪造一次后真 state 也不能再用
        assertFalse(support.checkState(session, "oidc:kc", state));
        String again = support.newState(session, "oidc:kc");
        assertNotEquals(state, again);
        assertFalse(support.checkState(session, "oidc:kc", null));
        String third = support.newState(session, "oidc:kc");
        assertTrue(support.checkState(session, "oidc:kc", third));
        assertFalse(support.checkState(session, "oidc:kc", third));
    }

    // ---------- 找人与登录 ----------

    @Test
    void 已对应的账号_换会话ID并绑定会话_跳到控制台() throws Exception {
        when(identities.findUserId("oidc:kc", "sub-1")).thenReturn(1L);
        MockHttpServletRequest request = request();
        String before = session.getId();
        MockHttpServletResponse response = new MockHttpServletResponse();
        support.finishLogin(METHOD, "sub-1", notBound(), request, response);
        assertEquals("/statistics", response.getRedirectedUrl());
        assertEquals(Boolean.TRUE, request.getSession().getAttribute("authenticated"));
        assertEquals(1L, request.getSession().getAttribute("userId"));
        assertNotEquals(before, request.getSession().getId());
    }

    @Test
    void 没有对应的账号且不自动建号_用调用方给的提示() throws Exception {
        assertEquals("尚未绑定，请先绑定", error(finish("nobody", notBound())));
        assertNull(session.getAttribute("authenticated"));
    }

    @Test
    void 对应的账号已被删除() throws Exception {
        when(identities.findUserId("oidc:kc", "sub-2")).thenReturn(2L);
        assertEquals("对应的本地用户不存在", error(finish("sub-2", notBound())));
    }

    @Test
    void 账号已禁用() throws Exception {
        when(identities.findUserId("oidc:kc", "sub-1")).thenReturn(1L);
        alice.setStatus(0);
        assertEquals("用户已禁用", error(finish("sub-1", notBound())));
        assertNull(session.getAttribute("authenticated"));
    }

    @Test
    void 两步验证要动态码时回到登录页输入() throws Exception {
        when(identities.findUserId("oidc:kc", "sub-1")).thenReturn(1L);
        when(twoFactor.policy()).thenReturn(TwoFactorService.Policy.OPTIONAL);
        when(twoFactor.isEligible(alice)).thenReturn(true);
        when(twoFactor.isEnrolled(1L)).thenReturn(true);
        assertEquals(ExternalLoginSupport.TWO_FACTOR_REDIRECT, finish("sub-1", notBound()).getRedirectedUrl());
    }

    // ---------- 自动建号 ----------

    @Test
    void 自动建号_用取到的资料建号后登录_不再同步资料() throws Exception {
        ExternalProfile profile = new ExternalProfile("Alice", "alice@example.com", null);
        List<ExternalProfile> provisionedWith = new ArrayList<>();
        AtomicInteger syncs = new AtomicInteger();
        ExternalLoginOptions options = notBound()
                .profileLoader(subject -> profile)
                .provisioner(p -> {
                    provisionedWith.add(p);
                    return alice;
                })
                .profileSync(syncCounting(syncs));
        assertEquals("/statistics", finish("sub-new", options).getRedirectedUrl());
        assertEquals(1, provisionedWith.size());
        assertSame(profile, provisionedWith.get(0));
        assertEquals(0, syncs.get());
    }

    @Test
    void 自动建号_取资料失败按空资料建号() throws Exception {
        List<ExternalProfile> provisionedWith = new ArrayList<>();
        ExternalLoginOptions options = notBound()
                .profileLoader(subject -> {
                    throw new IllegalStateException("boom");
                })
                .provisioner(p -> {
                    provisionedWith.add(p);
                    return alice;
                });
        assertEquals("/statistics", finish("sub-new", options).getRedirectedUrl());
        assertSame(ExternalProfile.empty(), provisionedWith.get(0));
    }

    @Test
    void 自动建号失败时提示() throws Exception {
        ExternalLoginOptions options = notBound().provisioner(p -> null);
        assertEquals("自动创建本地账号失败，请联系管理员", error(finish("sub-new", options)));
    }

    // ---------- 资料同步 ----------

    @Test
    void 已对应的账号_同步规则适用时按资料同步() throws Exception {
        when(identities.findUserId("oidc:kc", "sub-1")).thenReturn(1L);
        AtomicInteger syncs = new AtomicInteger();
        ExternalLoginOptions options = notBound()
                .profileLoader(subject -> new ExternalProfile("A", null, null))
                .profileSync(syncCounting(syncs));
        finish("sub-1", options);
        assertEquals(1, syncs.get());
    }

    @Test
    void 已对应的账号_同步规则不适用时不取资料() throws Exception {
        when(identities.findUserId("oidc:kc", "sub-1")).thenReturn(1L);
        AtomicInteger loads = new AtomicInteger();
        ExternalLoginOptions options = notBound()
                .profileLoader(subject -> {
                    loads.incrementAndGet();
                    return ExternalProfile.empty();
                })
                .profileSync(new ExternalProfileSync() {
                    @Override
                    public boolean appliesTo(User user) {
                        return false;
                    }

                    @Override
                    public void sync(User user, ExternalProfile profile) {
                        throw new AssertionError("不应同步");
                    }
                });
        finish("sub-1", options);
        assertEquals(0, loads.get());
    }

    @Test
    void 停用账号不取资料() throws Exception {
        when(identities.findUserId("oidc:kc", "sub-1")).thenReturn(1L);
        alice.setStatus(0);
        AtomicInteger loads = new AtomicInteger();
        ExternalLoginOptions options = notBound()
                .profileLoader(subject -> {
                    loads.incrementAndGet();
                    return ExternalProfile.empty();
                })
                .profileSync(syncCounting(new AtomicInteger()));
        finish("sub-1", options);
        assertEquals(0, loads.get());
    }

    // ---------- 回跳地址 ----------

    @Test
    void 错误地址按UTF8编码_空提示用默认文案() throws Exception {
        assertEquals("/index.html?sso_error=%E7%99%BB%E5%BD%95%E5%A4%B1%E8%B4%A5", ExternalLoginSupport.errorUrl(null));
        assertEquals("/index.html?sso_error=a+b", ExternalLoginSupport.errorUrl("a b"));
    }

    private static ExternalProfileSync syncCounting(AtomicInteger counter) {
        return new ExternalProfileSync() {
            @Override
            public boolean appliesTo(User user) {
                return true;
            }

            @Override
            public void sync(User user, ExternalProfile profile) {
                counter.incrementAndGet();
            }
        };
    }
}
