package com.opsflow.integration.ldap;

import com.opsflow.integration.radius.LoginFlowFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * LDAP 和 RADIUS 同时启用、本地没有账号时（D5）：先 LDAP；LDAP 判定没有这个人才试 RADIUS。
 * LDAP 密码错、LDAP 不可用都不再试 RADIUS，避免一次输入两边各计一次失败。
 */
class LdapRadiusOrderTest {

    private static EmbeddedLdap ldap;
    private LoginFlowFixture f;

    @BeforeAll
    static void start() throws Exception {
        ldap = new EmbeddedLdap();
        LoginFlowFixture.useTestKey(true);
    }

    @AfterAll
    static void stop() throws Exception {
        LoginFlowFixture.useTestKey(false);
        ldap.close();
    }

    @BeforeEach
    void setUp() throws Exception {
        f = new LoginFlowFixture();
        enableLdap(ldap.ldapUrl());
    }

    @AfterEach
    void tearDown() {
        f.close();
    }

    private void enableLdap(String url) {
        Map<String, Object> form = new HashMap<>();
        form.put("enabled", true);
        form.put("url", url);
        form.put("bindDn", EmbeddedLdap.READER_DN);
        form.put("bindPassword", EmbeddedLdap.READER_PASSWORD);
        form.put("baseDn", EmbeddedLdap.BASE_DN);
        form.put("userFilter", "(uid={0})");
        form.put("connectTimeoutMs", 1000);
        form.put("readTimeoutMs", 1000);
        f.ldapConfig.save(form);
    }

    @Test
    void ldapUserLogsInThroughLdapWithoutAskingRadius() {
        assertEquals(true, f.login("alice", EmbeddedLdap.ALICE_PASSWORD).get("success"));
        assertEquals("ldap", f.users.get(0).getSource());
        assertEquals(0, f.radius.requests.get());
    }

    @Test
    void userUnknownToLdapFallsThroughToRadius() {
        Map<String, Object> r = f.login("rita", "rita-pass");
        assertEquals(true, r.get("success"), String.valueOf(r));
        assertEquals("radius", f.users.get(0).getSource());
        assertEquals(0, f.guard.lockedSeconds("rita"));
    }

    @Test
    void wrongLdapPasswordDoesNotTryRadius() {
        // RADIUS 里 alice 的密码是 radius-alice，但 LDAP 里有 alice：只按 LDAP 判
        Map<String, Object> r = f.login("alice", "radius-alice");
        assertEquals("用户名或密码错误", r.get("message"));
        assertEquals(0, f.radius.requests.get());
    }

    @Test
    void unknownEverywhereCountsOnce() {
        for (int i = 0; i < 4; i++) {
            assertEquals("用户名或密码错误", f.login("nobody", "x").get("message"));
        }
        assertEquals(0, f.guard.lockedSeconds("nobody"), "4 次只计 4 次，不是 8 次");
        f.login("nobody", "x");
        assertTrue(f.guard.lockedSeconds("nobody") > 0);
    }

    @Test
    void unreachableLdapDoesNotFallThroughToRadius() throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = s.getLocalPort();
        }
        enableLdap("ldap://127.0.0.1:" + port);
        Map<String, Object> r = f.login("rita", "rita-pass");
        assertTrue(String.valueOf(r.get("message")).contains("LDAP 服务暂不可用"), String.valueOf(r));
        assertEquals(0, f.radius.requests.get(), "LDAP 判断不了有没有这个人时不改走 RADIUS");
    }

    @Test
    void existingRadiusAccountGoesStraightToRadius() {
        f.localUser("rita", "unused", "radius", 1);
        assertEquals(true, f.login("rita", "rita-pass").get("success"));
    }
}
