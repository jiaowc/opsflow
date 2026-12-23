package com.opsflow.integration.ldap;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 测试用内嵌 LDAP 的监听地址：别的进程不能再单独绑上「127.0.0.1:同一端口」把测试的连接接走。
 * <p>背景：LdapLoginFlowTest 偶发 7 个用例同时失败（「LDAP connection has been closed」→「配置有误」）。
 * 内嵌 LDAP 原来监听通配地址、测试连 localhost；在 macOS（BSD 语义）上，另一个进程（Java 默认
 * SO_REUSEADDR=true）还能单独绑上 127.0.0.1:同一端口，发往 127.0.0.1 的连接会落到它那里。
 * 在测试里手动抢绑能稳定复现同样的 7 个失败，但真实条件下没有复现出端口被抢，
 * 所以这里只能排除「抢绑」这一种可能，不能证明它就是历史失败的原因。
 * <p>Linux 上监听中的通配端口本来就会拦住这种绑定，这个用例在 Linux CI 上修复前后都通过，
 * 是 macOS 上的回归测试。
 */
class EmbeddedLdapListenTest {

    private static EmbeddedLdap ldap;

    @BeforeAll
    static void start() throws Exception {
        ldap = new EmbeddedLdap();
    }

    @AfterAll
    static void stop() throws Exception {
        ldap.close();
    }

    @Test
    void otherProcessCannotTakeOverLdapPortOnLoopback() {
        assertCannotBindLoopback(ldap.ldapPort());
    }

    @Test
    void otherProcessCannotTakeOverLdapsPortOnLoopback() {
        assertCannotBindLoopback(ldap.ldapsPort());
    }

    @Test
    void urlsUseLoopbackAddressNotLocalhost() {
        // localhost 可能解析成 IPv4 或 IPv6，和监听地址不一致时连不上，或连到别的进程
        assertEquals("ldap://127.0.0.1:" + ldap.ldapPort(), ldap.ldapUrl());
        assertEquals("ldaps://127.0.0.1:" + ldap.ldapsPort(), ldap.ldapsUrl());
    }

    private static void assertCannotBindLoopback(int port) {
        assertThrows(BindException.class, () -> {
            try (ServerSocket other = new ServerSocket()) {
                other.setReuseAddress(true);
                other.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
            }
        }, "127.0.0.1:" + port + " 能被别的监听者绑上，测试的连接可能被接走");
    }
}
