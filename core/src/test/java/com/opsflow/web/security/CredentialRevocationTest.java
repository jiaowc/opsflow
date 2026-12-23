package com.opsflow.web.security;

import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.opsflow.api.dto.UserDTO;
import com.opsflow.common.util.PasswordHasher;
import com.opsflow.dao.mapper.PermissionMapper;
import com.opsflow.dao.mapper.ProjectMapper;
import com.opsflow.dao.mapper.ProjectMemberMapper;
import com.opsflow.dao.mapper.RoleMapper;
import com.opsflow.dao.mapper.RolePermissionMapper;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.mapper.UserRoleMapper;
import com.opsflow.dao.model.User;
import com.opsflow.integration.ldap.LdapLoginService;
import com.opsflow.service.ExternalIdentityService;
import com.opsflow.service.InboxMessageService;
import com.opsflow.service.PermissionService;
import com.opsflow.service.TwoFactorService;
import com.opsflow.web.controller.AuthController;
import com.opsflow.web.controller.TwoFactorAdminController;
import com.opsflow.web.controller.TwoFactorController;
import com.opsflow.web.controller.UserController;
import com.opsflow.web.interceptor.AuthInterceptor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.http.HttpSession;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BP-04：改密码、管理员重置密码、重置两步验证、本人解绑或更换验证器之后，该用户的其他会话要失效；
 * 本人操作时当前会话保持登录。只改姓名等资料不影响会话。
 * <p>用最小的 Spring 容器装配真实的登录、用户管理、两步验证控制器和鉴权拦截器，用户表换成内存假数据：
 * {@code userMapper.update(null, wrapper)} 视为给 wrapper 里那个 id 的凭证版本号加 1。</p>
 */
@SuppressWarnings({"unchecked", "rawtypes"})
class CredentialRevocationTest {

    private static final String PASSWORD = "Kx7#pQ2!vLm9";
    private static final String NEW_PASSWORD = "Zq8$wN3@rTb6";
    private static final long ADMIN = 1L;
    private static final long U1 = 2L;

    private final Map<Long, User> users = new HashMap<>();
    private final Map<Long, Integer> versions = new HashMap<>();
    private TwoFactorService.Policy policy = TwoFactorService.Policy.OFF;

    private UserMapper userMapper;
    private TwoFactorService twoFactorService;
    private AnnotationConfigApplicationContext ctx;
    private AuthController auth;
    private UserController userController;
    private TwoFactorController twoFactor;
    private TwoFactorAdminController twoFactorAdmin;
    private AuthInterceptor interceptor;

    @BeforeEach
    void setUp() {
        users.put(ADMIN, user(ADMIN, "admin"));
        users.put(U1, user(U1, "u1"));

        userMapper = mock(UserMapper.class);
        when(userMapper.selectById(anyLong())).thenAnswer(i -> snapshot((Long) i.getArgument(0)));
        when(userMapper.selectOne(any(Wrapper.class))).thenAnswer(i -> snapshot(U1));
        when(userMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(userMapper.selectList(any(Wrapper.class))).thenReturn(Collections.emptyList());
        when(userMapper.updateById(any(User.class))).thenAnswer(i -> {
            User patch = i.getArgument(0);
            User stored = users.get(patch.getId());
            if (patch.getPassword() != null) {
                stored.setPassword(patch.getPassword());
            }
            if (patch.getRealName() != null) {
                stored.setRealName(patch.getRealName());
            }
            return 1;
        });
        when(userMapper.update(any(), any(Wrapper.class))).thenAnswer(i -> {
            Long id = idIn(i.getArgument(1));
            if (id != null) {
                versions.merge(id, 1, Integer::sum);
            }
            return 1;
        });

        twoFactorService = mock(TwoFactorService.class);
        when(twoFactorService.policy()).thenAnswer(i -> policy);
        when(twoFactorService.isEligible(any())).thenReturn(true);
        when(twoFactorService.isEnrolled(anyLong())).thenReturn(true);
        when(twoFactorService.verify(anyLong(), any(), any())).thenReturn(TwoFactorService.Verification.CODE_OK);
        when(twoFactorService.confirmEnroll(anyLong(), anyString(), any())).thenReturn(Arrays.asList("r1", "r2"));

        PermissionService permissionService = mock(PermissionService.class);
        when(permissionService.listRoleCodesByUserId(anyLong())).thenReturn(Collections.singletonList("ADMIN"));
        when(permissionService.listPermissionCodesByUserId(anyLong())).thenReturn(Collections.singletonList("*"));
        when(permissionService.hasAnyPermission(any(), any())).thenReturn(true);

        LdapLoginService ldap = mock(LdapLoginService.class);
        when(ldap.shouldUseLdap(any())).thenReturn(false);
        UserRoleMapper userRoleMapper = mock(UserRoleMapper.class);
        when(userRoleMapper.selectRoleIdsByUserId(anyLong())).thenReturn(Collections.emptyList());

        ctx = new AnnotationConfigApplicationContext();
        bean(UserMapper.class, userMapper);
        bean(RoleMapper.class, mock(RoleMapper.class));
        bean(UserRoleMapper.class, userRoleMapper);
        bean(PermissionMapper.class, mock(PermissionMapper.class));
        bean(RolePermissionMapper.class, mock(RolePermissionMapper.class));
        bean(ProjectMemberMapper.class, mock(ProjectMemberMapper.class));
        bean(ProjectMapper.class, mock(ProjectMapper.class));
        bean(TwoFactorService.class, twoFactorService);
        bean(ExternalIdentityService.class, mock(ExternalIdentityService.class));
        bean(InboxMessageService.class, mock(InboxMessageService.class));
        bean(PermissionService.class, permissionService);
        bean(LdapLoginService.class, ldap);
        ctx.register(AuthController.class, UserController.class, TwoFactorController.class,
                TwoFactorAdminController.class, AuthInterceptor.class);
        ctx.scan("com.opsflow.web.security");
        ctx.refresh();

        auth = ctx.getBean(AuthController.class);
        userController = ctx.getBean(UserController.class);
        twoFactor = ctx.getBean(TwoFactorController.class);
        twoFactorAdmin = ctx.getBean(TwoFactorAdminController.class);
        interceptor = ctx.getBean(AuthInterceptor.class);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        if (ctx != null) {
            ctx.close();
        }
    }

    // ---------- 会触发作废的操作 ----------

    @Test
    void changingOwnPasswordEndsOtherSessionsButKeepsCurrentOne() {
        HttpSession a = login();
        HttpSession b = login();
        Map<String, String> body = new HashMap<>();
        body.put("oldPassword", PASSWORD);
        body.put("newPassword", NEW_PASSWORD);
        assertEquals(true, auth.changePassword(body, a).get("success"));

        assertFalse(allowed(b), "另一个会话在改密后必须失效");
        assertTrue(allowed(a), "改密的当前会话保持登录");
    }

    @Test
    void adminSettingNewPasswordEndsUsersSessions() {
        HttpSession b = login();
        actAs(ADMIN);
        UserDTO req = new UserDTO();
        req.setPassword(NEW_PASSWORD);
        userController.updateUser(U1, req);

        assertFalse(allowed(b), "管理员重置密码后，用户原有的会话必须失效");
    }

    @Test
    void adminResettingTwoFactorEndsUsersSessions() {
        HttpSession b = login();
        actAs(ADMIN);
        twoFactorAdmin.reset(U1);

        assertFalse(allowed(b), "管理员重置两步验证后，用户原有的会话必须失效");
    }

    @Test
    void disablingOwnTwoFactorEndsOtherSessions() {
        HttpSession a = login();
        HttpSession b = login();
        policy = TwoFactorService.Policy.OPTIONAL;
        Map<String, String> body = Collections.singletonMap("code", "123456");
        assertEquals(true, twoFactor.disable(body, a).get("success"));

        assertFalse(allowed(b), "本人解绑验证器后，其他会话必须失效");
        assertTrue(allowed(a), "解绑的当前会话保持登录");
    }

    @Test
    void replacingOwnAuthenticatorEndsOtherSessions() {
        HttpSession a = login();
        HttpSession b = login();
        policy = TwoFactorService.Policy.OPTIONAL;
        a.setAttribute(TwoFactorSession.ENROLL_SECRET, "JBSWY3DPEHPK3PXP");
        a.setAttribute(TwoFactorSession.ENROLL_AT, System.currentTimeMillis());
        a.setAttribute(TwoFactorSession.ENROLL_REPLACE, Boolean.TRUE);
        Map<String, Object> r = twoFactor.confirmEnroll(Collections.singletonMap("code", "123456"), a);
        assertEquals(true, r.get("success"), String.valueOf(r));

        assertFalse(allowed(b), "更换验证器后，其他会话必须失效");
        assertTrue(allowed(a), "更换验证器的当前会话保持登录");
    }

    @Test
    void currentUserEndpointReportsLoggedOutAfterRevocation() {
        HttpSession b = login();
        actAs(ADMIN);
        UserDTO req = new UserDTO();
        req.setPassword(NEW_PASSWORD);
        userController.updateUser(U1, req);

        Map<String, Object> me = auth.getCurrentUser(b);
        assertEquals(false, me.get("authenticated"), "/api/auth/user 也要认出已作废的会话");
    }

    // ---------- 对照：不触发作废 ----------

    @Test
    void editingProfileWithoutPasswordKeepsSessions() {
        HttpSession b = login();
        actAs(ADMIN);
        UserDTO req = new UserDTO();
        req.setRealName("新名字");
        userController.updateUser(U1, req);

        assertTrue(allowed(b), "只改姓名不影响已登录的会话");
    }

    @Test
    void enrollingForTheFirstTimeKeepsSessions() {
        HttpSession a = login();
        HttpSession b = login();
        policy = TwoFactorService.Policy.OPTIONAL;
        when(twoFactorService.isEnrolled(anyLong())).thenReturn(false);
        a.setAttribute(TwoFactorSession.ENROLL_SECRET, "JBSWY3DPEHPK3PXP");
        a.setAttribute(TwoFactorSession.ENROLL_AT, System.currentTimeMillis());
        assertEquals(true, twoFactor.confirmEnroll(Collections.singletonMap("code", "123456"), a).get("success"));

        assertTrue(allowed(b), "首次绑定验证器不作废其他会话");
    }

    // ---------- 工具 ----------

    private HttpSession login() {
        Map<String, String> body = new HashMap<>();
        body.put("username", "u1");
        body.put("password", currentPassword());
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/login");
        Map<String, Object> r = auth.login(body, request);
        assertEquals(true, r.get("success"), String.valueOf(r));
        HttpSession session = request.getSession(false);
        assertNotNull(session);
        return session;
    }

    /** 测试里 u1 的密码只会从 PASSWORD 改成 NEW_PASSWORD */
    private String currentPassword() {
        return PasswordHasher.matches(PASSWORD, users.get(U1).getPassword()) ? PASSWORD : NEW_PASSWORD;
    }

    /** 拦截器是否放行这个会话的一次普通接口请求 */
    private boolean allowed(HttpSession session) {
        if (((MockHttpSession) session).isInvalid()) {
            return false;
        }
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/pipeline/list");
        request.setSession(session);
        try {
            return interceptor.preHandle(request, new MockHttpServletResponse(), new Object());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void actAs(long userId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("authenticated", true);
        session.setAttribute("userId", userId);
        request.setSession(session);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private User snapshot(Long id) {
        User stored = users.get(id);
        if (stored == null) {
            return null;
        }
        User copy = new User();
        BeanUtils.copyProperties(stored, copy);
        // 修复前没有这个字段：找不到就不设，测试照常编译、照常运行（结果是断言失败）
        if (ReflectionUtils.findField(User.class, "credentialVersion") != null) {
            ReflectionTestUtils.setField(copy, "credentialVersion", versions.getOrDefault(id, 0));
        }
        return copy;
    }

    private static Long idIn(Object wrapper) {
        if (!(wrapper instanceof AbstractWrapper)) {
            return null;
        }
        AbstractWrapper<?, ?, ?> w = (AbstractWrapper<?, ?, ?>) wrapper;
        // 条件的参数在生成 SQL 片段时才登记，先生成一次
        w.getSqlSegment();
        for (Object v : w.getParamNameValuePairs().values()) {
            if (v instanceof Long) {
                return (Long) v;
            }
        }
        return null;
    }

    private static User user(long id, String username) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        u.setSource("local");
        u.setStatus(1);
        u.setPassword(PasswordHasher.hash(PASSWORD));
        return u;
    }

    private <T> void bean(Class<T> type, T instance) {
        ctx.getBeanFactory().registerSingleton(type.getSimpleName(), instance);
    }
}
