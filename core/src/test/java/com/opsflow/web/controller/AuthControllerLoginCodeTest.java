package com.opsflow.web.controller;

import com.opsflow.common.util.PasswordHasher;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.model.User;
import com.opsflow.integration.ldap.LdapLoginService;
import com.opsflow.web.security.LoginAttemptGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Constructor;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 登录失败的返回带机器可读的 code（登录页按它选提示颜色）：锁定 locked、已禁用 disabled、
 * 用户名或密码错误 bad_credentials（本地和 LDAP 都是）。只加字段，message 文案不变；其他失败不带 code。
 */
class AuthControllerLoginCodeTest {

    private static final String PASSWORD = "Kx7#pQ2!vLm9";

    private final UserMapper userMapper = mock(UserMapper.class);
    private final LdapLoginService ldap = mock(LdapLoginService.class);
    private final LoginAttemptGuard guard = new LoginAttemptGuard();
    private final AuthController controller = new AuthController();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(controller, "userMapper", userMapper);
        ReflectionTestUtils.setField(controller, "ldapLoginService", ldap);
        ReflectionTestUtils.setField(controller, "loginAttemptGuard", guard);
        when(ldap.shouldUseLdap(any())).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            return u != null && "ldap".equals(u.getSource());
        });
    }

    @Test
    void 密码错误_code为bad_credentials_文案不变() {
        when(userMapper.selectOne(any())).thenReturn(user("alice", "local", 1));
        Map<String, Object> r = login("alice", "wrong-password");
        assertEquals(false, r.get("success"));
        assertEquals("bad_credentials", r.get("code"));
        assertEquals("用户名或密码错误", r.get("message"));
    }

    @Test
    void 用户不存在_同样是bad_credentials() {
        when(userMapper.selectOne(any())).thenReturn(null);
        Map<String, Object> r = login("nobody", PASSWORD);
        assertEquals("bad_credentials", r.get("code"));
        assertEquals("用户名或密码错误", r.get("message"));
    }

    @Test
    void LDAP密码错误_code为bad_credentials_其他LDAP失败不带code() throws Exception {
        User bob = user("bob", "ldap", 1);
        when(userMapper.selectOne(any())).thenReturn(bob);
        when(ldap.login(eq("bob"), anyString(), any()))
                .thenReturn(outcome(LdapLoginService.Status.BAD_CREDENTIALS, "用户名或密码错误"));
        Map<String, Object> bad = login("bob", "wrong-password");
        assertEquals("bad_credentials", bad.get("code"));
        assertEquals("用户名或密码错误", bad.get("message"));

        when(ldap.login(eq("bob"), anyString(), any()))
                .thenReturn(outcome(LdapLoginService.Status.UNAVAILABLE, "LDAP 服务暂不可用，请稍后再试"));
        Map<String, Object> down = login("bob", PASSWORD);
        assertNull(down.get("code"));
        assertEquals("LDAP 服务暂不可用，请稍后再试", down.get("message"));
    }

    @Test
    void 连续失败被锁定_code为locked_文案不变() {
        when(userMapper.selectOne(any())).thenReturn(user("alice", "local", 1));
        for (int i = 0; i < 5; i++) {
            login("alice", "wrong-password");
        }
        Map<String, Object> r = login("alice", PASSWORD);
        assertEquals(false, r.get("success"));
        assertEquals("locked", r.get("code"));
        assertEquals("登录失败次数过多，请 15 分钟后再试", r.get("message"));
    }

    @Test
    void 用户已禁用_code为disabled_文案不变() {
        when(userMapper.selectOne(any())).thenReturn(user("carol", "local", 0));
        Map<String, Object> r = login("carol", PASSWORD);
        assertEquals(false, r.get("success"));
        assertEquals("disabled", r.get("code"));
        assertEquals("用户已禁用", r.get("message"));
    }

    @Test
    void 用户名或密码为空_不带code() {
        Map<String, Object> r = login("", "");
        assertFalse((Boolean) r.get("success"));
        assertNull(r.get("code"));
        assertEquals("用户名和密码不能为空", r.get("message"));
    }

    private Map<String, Object> login(String username, String password) {
        Map<String, String> body = new HashMap<>();
        body.put("username", username);
        body.put("password", password);
        return controller.login(body, new MockHttpServletRequest("POST", "/api/auth/login"));
    }

    private static User user(String username, String source, int status) {
        User u = new User();
        u.setId(1L);
        u.setUsername(username);
        u.setSource(source);
        u.setStatus(status);
        u.setPassword("ldap".equals(source) ? null : PasswordHasher.hash(PASSWORD));
        return u;
    }

    private static LdapLoginService.Outcome outcome(LdapLoginService.Status status, String message) throws Exception {
        Constructor<LdapLoginService.Outcome> c = LdapLoginService.Outcome.class.getDeclaredConstructor(
                LdapLoginService.Status.class, User.class, String.class);
        c.setAccessible(true);
        return c.newInstance(status, null, message);
    }
}
