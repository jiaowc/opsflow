package com.opsflow.web.controller;

import com.opsflow.common.util.PasswordHasher;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.model.User;
import com.opsflow.integration.ldap.LdapLoginService;
import com.opsflow.service.PermissionService;
import com.opsflow.service.impl.TwoFactorTestSupport;
import com.opsflow.web.security.LoginAttemptGuard;
import com.opsflow.web.security.LoginSessionBinder;
import com.opsflow.web.security.SessionPermissionResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 登录锁定不能被绕过（BP-03）：库按 utf8mb4_unicode_ci 把「ädmin」「ａｄｍｉｎ」匹配到 admin，
 * 这些变体不能各有一份失败次数；修改密码时旧密码连错也要计数（BP-10）。
 */
class LoginLockoutBypassTest {

    private static final String PASSWORD = "Kx7#pQ2!vLm9";
    private static final String[] VARIANTS = {"ädmin", "ａｄｍｉｎ", "Admin", "àdmin", "admín"};

    private final TwoFactorTestSupport t = new TwoFactorTestSupport();
    private final UserMapper userMapper = t.userMapper;
    private final LoginAttemptGuard guard = new LoginAttemptGuard();
    private final AuthController controller = new AuthController();
    private final User admin = new User();

    @BeforeEach
    void setUp() {
        admin.setId(1L);
        admin.setUsername("admin");
        admin.setSource("local");
        admin.setStatus(1);
        admin.setPassword(PasswordHasher.hash(PASSWORD));

        PermissionService permissions = mock(PermissionService.class);
        when(permissions.listRoleCodesByUserId(anyLong())).thenReturn(Collections.singletonList("ADMIN"));
        when(permissions.listPermissionCodesByUserId(anyLong())).thenReturn(Collections.singletonList("*"));
        SessionPermissionResolver resolver = mock(SessionPermissionResolver.class);
        LoginSessionBinder binder = new LoginSessionBinder();
        ReflectionTestUtils.setField(binder, "sessionPermissionResolver", resolver);
        com.opsflow.web.security.SessionAccountChecker checker = new com.opsflow.web.security.SessionAccountChecker();
        ReflectionTestUtils.setField(checker, "userMapper", userMapper);
        ReflectionTestUtils.setField(binder, "sessionAccountChecker", checker);
        ReflectionTestUtils.setField(controller, "sessionAccountChecker", checker);
        LdapLoginService ldap = mock(LdapLoginService.class);
        when(ldap.shouldUseLdap(any())).thenReturn(false);

        ReflectionTestUtils.setField(controller, "userMapper", userMapper);
        ReflectionTestUtils.setField(controller, "ldapLoginService", ldap);
        ReflectionTestUtils.setField(controller, "loginAttemptGuard", guard);
        ReflectionTestUtils.setField(controller, "sessionPermissionResolver", resolver);
        ReflectionTestUtils.setField(controller, "twoFactorService", t.service);
        com.opsflow.web.security.TwoFactorLoginGate gate = new com.opsflow.web.security.TwoFactorLoginGate();
        ReflectionTestUtils.setField(gate, "permissionService", permissions);
        ReflectionTestUtils.setField(gate, "loginSessionBinder", binder);
        ReflectionTestUtils.setField(gate, "twoFactorService", ReflectionTestUtils.getField(controller, "twoFactorService"));
        ReflectionTestUtils.setField(controller, "twoFactorLoginGate", gate);

        // 模拟 utf8mb4_unicode_ci：变体用户名都查到 admin 这一行
        when(userMapper.selectOne(any())).thenReturn(admin);
        when(userMapper.selectById(1L)).thenReturn(admin);
    }

    private Map<String, Object> login(String username, String password) {
        Map<String, String> body = new HashMap<>();
        body.put("username", username);
        body.put("password", password);
        return controller.login(body, new MockHttpServletRequest("POST", "/api/auth/login"));
    }

    @Test
    void variantUsernameCannotLoginWhileAccountIsLocked() {
        for (int i = 0; i < 5; i++) {
            login("admin", "wrong-" + i);
        }
        for (String variant : VARIANTS) {
            Map<String, Object> r = login(variant, PASSWORD);
            assertEquals(false, r.get("success"), variant + " 不能绕过 admin 的锁定");
            assertTrue(String.valueOf(r.get("message")).contains("失败次数过多"), variant + "：" + r.get("message"));
        }
    }

    @Test
    void failuresWithVariantUsernamesCountTowardsTheRealAccount() {
        for (String variant : VARIANTS) {
            login(variant, "wrong");
        }
        assertTrue(guard.lockedSeconds("admin") > 0, "5 个变体各错 1 次，admin 应已锁定");
        Map<String, Object> r = login("admin", PASSWORD);
        assertEquals(false, r.get("success"));
    }

    @Test
    void unknownUsernameIsStillCountedByInput() {
        when(userMapper.selectOne(any())).thenReturn(null);
        for (int i = 0; i < 5; i++) {
            login("nobody", "wrong");
        }
        assertTrue(guard.lockedSeconds("nobody") > 0);
    }

    // ---------- 修改密码：旧密码连错（BP-10） ----------

    private MockHttpSession loggedIn() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("authenticated", true);
        session.setAttribute("userId", 1L);
        session.setAttribute("user", "admin");
        return session;
    }

    private Map<String, Object> changePassword(MockHttpSession session, String oldPassword) {
        Map<String, String> body = new HashMap<>();
        body.put("oldPassword", oldPassword);
        body.put("newPassword", "Zq8$wN3@rTb6");
        return controller.changePassword(body, session);
    }

    @Test
    void wrongOldPasswordFiveTimesEndsSessionAndLocksAccount() {
        MockHttpSession session = loggedIn();
        for (int i = 0; i < 4; i++) {
            Map<String, Object> r = changePassword(session, "wrong-" + i);
            assertEquals(false, r.get("success"));
            assertFalse(session.isInvalid(), "第 " + (i + 1) + " 次还不作废会话");
        }
        Map<String, Object> r = changePassword(session, "wrong-4");
        assertEquals(false, r.get("success"));
        assertTrue(session.isInvalid(), "旧密码连错 5 次作废当前会话");
        assertTrue(guard.lockedSeconds("admin") > 0, "旧密码连错计入登录锁定");
    }

    @Test
    void correctOldPasswordIsRejectedWhileLocked() {
        for (int i = 0; i < 5; i++) {
            login("admin", "wrong-" + i);
        }
        Map<String, Object> r = changePassword(loggedIn(), PASSWORD);
        assertEquals(false, r.get("success"), "锁定期间不能改密码");
        assertTrue(String.valueOf(r.get("message")).contains("失败次数过多"), String.valueOf(r.get("message")));
    }

    @Test
    void wrongOldPasswordInDifferentSessionsStillCounts() {
        for (int i = 0; i < 5; i++) {
            changePassword(loggedIn(), "wrong-" + i);
        }
        assertTrue(guard.lockedSeconds("admin") > 0, "换会话接着试也要计数");
    }
}
