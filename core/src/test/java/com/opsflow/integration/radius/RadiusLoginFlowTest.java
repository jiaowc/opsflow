package com.opsflow.integration.radius;

import com.opsflow.common.util.PasswordHasher;
import com.opsflow.dao.model.User;
import com.opsflow.dao.model.UserRole;
import com.opsflow.web.audit.AuditLogInterceptor;
import com.opsflow.web.security.TwoFactorLoginGate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 登录页走 RADIUS 的完整流程：AuthController.login + RadiusLoginService + 测试用 RADIUS 服务器。
 * 路由规则照 LDAP：本地已有来源不是 radius 的同名账号只验本地密码；来源 radius、或本地没有且 RADIUS 已启用时走 RADIUS。
 */
class RadiusLoginFlowTest {

    private LoginFlowFixture f;

    @BeforeAll
    static void key() {
        LoginFlowFixture.useTestKey(true);
    }

    @AfterAll
    static void resetKey() {
        LoginFlowFixture.useTestKey(false);
    }

    @BeforeEach
    void setUp() throws Exception {
        f = new LoginFlowFixture();
    }

    @AfterEach
    void tearDown() {
        f.close();
    }

    @Test
    void firstLoginCreatesRadiusUserWithDefaultRole() {
        Map<String, Object> r = f.login("rita", "rita-pass");

        assertEquals(true, r.get("success"), String.valueOf(r));
        assertEquals(false, r.get("mustChangePassword"), "弱口令检查只针对本地账号");
        assertEquals(1, f.users.size());
        User created = f.users.get(0);
        assertEquals("radius", created.getSource());
        assertFalse(PasswordHasher.matches("rita-pass", created.getPassword()), "不保存 RADIUS 密码");
        ArgumentCaptor<UserRole> role = ArgumentCaptor.forClass(UserRole.class);
        verify(f.userRoleMapper).insert(role.capture());
        assertEquals(4L, role.getValue().getRoleId());
        assertEquals("【RADIUS】", f.lastRequest.getAttribute(AuditLogInterceptor.ATTR_REMARK), "审计摘要标明来源");
    }

    @Test
    void autoCreateOffRejectsUnknownAccountsWithoutCountingFailure() {
        f.set("autoCreateUser", false);

        Map<String, Object> r = f.login("rita", "rita-pass");
        assertEquals(false, r.get("success"));
        assertTrue(String.valueOf(r.get("message")).contains("管理员"), String.valueOf(r));
        assertTrue(f.users.isEmpty());
        assertEquals(0, f.guard.lockedSeconds("rita"));

        // 管理员预先建好来源为 radius 的账号后可以登录
        f.localUser("rita", "unused", "radius", 1);
        assertEquals(true, f.login("rita", "rita-pass").get("success"));
    }

    @Test
    void wrongPasswordCountsTowardsLockout() {
        for (int i = 0; i < 5; i++) {
            Map<String, Object> r = f.login("rita", "wrong");
            assertEquals("用户名或密码错误", r.get("message"));
        }
        Map<String, Object> locked = f.login("rita", "rita-pass");
        assertTrue(String.valueOf(locked.get("message")).contains("次数过多"), String.valueOf(locked));
    }

    @Test
    void localAccountWithSameNameIsNotTakenOverByRadius() {
        f.localUser("alice", "local-pass", "local", 1);
        assertEquals(false, f.login("alice", "radius-alice").get("success"));
        assertEquals(true, f.login("alice", "local-pass").get("success"));
        assertEquals(0, f.radius.requests.get(), "本地账号不发 RADIUS 请求");
    }

    @Test
    void disabledRadiusUserCannotLogIn() {
        f.localUser("rita", "unused", "radius", 0);
        assertEquals("用户已禁用", f.login("rita", "rita-pass").get("message"));
    }

    @Test
    void unavailableServerDoesNotCountAsFailure() {
        f.radius.mode = FakeRadiusServer.Mode.SILENT;
        for (int i = 0; i < 6; i++) {
            Map<String, Object> r = f.login("rita", "rita-pass");
            assertTrue(String.valueOf(r.get("message")).contains("暂不可用"), String.valueOf(r));
        }
        assertEquals(0, f.guard.lockedSeconds("rita"));
    }

    @Test
    void challengeIsExplained() {
        f.radius.mode = FakeRadiusServer.Mode.CHALLENGE;
        Map<String, Object> r = f.login("rita", "rita-pass");
        assertEquals(false, r.get("success"));
        assertTrue(String.valueOf(r.get("message")).contains("密码+动态码"), String.valueOf(r));
        assertEquals(0, f.guard.lockedSeconds("rita"));
    }

    @Test
    void radiusDisabledMeansLocalOnly() {
        f.set("enabled", false);
        assertEquals("用户名或密码错误", f.login("rita", "rita-pass").get("message"));
        assertEquals(0, f.radius.requests.get());
        f.localUser("bob", "unused", "radius", 1);
        assertTrue(String.valueOf(f.login("bob", "x").get("message")).contains("未启用"));
    }

    @Test
    void radiusUserGetsPlatformTwoFactorUnlessSkipped() {
        com.opsflow.service.impl.TwoFactorTestSupport t = new com.opsflow.service.impl.TwoFactorTestSupport();
        t.policy(com.opsflow.service.TwoFactorService.Policy.REQUIRED);
        ReflectionTestUtils.setField(f.controller, "twoFactorService", t.service);
        TwoFactorLoginGate gate = (TwoFactorLoginGate) ReflectionTestUtils.getField(f.controller, "twoFactorLoginGate");
        ReflectionTestUtils.setField(gate, "twoFactorService", t.service);
        f.localUser("rita", "unused", "radius", 1);
        t.enroll(f.users.get(0).getId());

        assertEquals("two_factor", f.login("rita", "rita-pass").get("step"), "radius 账号同 LDAP 一样要动态码");
    }

    @Test
    void radiusIsNotCalledWhenNoServerIsReachableForLocalUsers() {
        f.localUser("admin", "Admin-pass-123", "local", 1);
        f.radius.mode = FakeRadiusServer.Mode.SILENT;
        assertEquals(true, f.login("admin", "Admin-pass-123").get("success"));
        // 原来用「400 毫秒内完成」证明没去问 RADIUS，机器忙时会误报；直接数请求：服务器不应答，问了就会等满超时
        assertEquals(0, f.radius.requests.get(), "本地登录不等 RADIUS");
        verify(f.userRoleMapper, never()).insert(any(UserRole.class));
    }
}
