package com.opsflow.web.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 可信代理网段的判断：CIDR 边界、IPv6、带端口的写法、非 IP 字面量（BP-13） */
class ClientIpResolverTest {

    private final ClientIpResolver resolver = new ClientIpResolver();

    @Test
    void 默认网段_本机和内网可信_公网不可信() {
        assertTrue(resolver.isTrusted("127.0.0.1"));
        assertTrue(resolver.isTrusted("10.255.255.255"));
        assertTrue(resolver.isTrusted("172.16.0.1"));
        assertTrue(resolver.isTrusted("172.31.255.255"));
        assertTrue(resolver.isTrusted("192.168.0.1"));
        assertTrue(resolver.isTrusted("::1"));
        assertTrue(resolver.isTrusted("fd00::1"));
        assertFalse(resolver.isTrusted("172.32.0.1"), "172.16.0.0/12 不含 172.32");
        assertFalse(resolver.isTrusted("172.15.255.255"));
        assertFalse(resolver.isTrusted("11.0.0.1"));
        assertFalse(resolver.isTrusted("8.8.8.8"));
        assertFalse(resolver.isTrusted("2001:db8::1"));
    }

    @Test
    void 非IP字面量一律不可信_也不做DNS解析() {
        assertFalse(resolver.isTrusted("localhost"));
        assertFalse(resolver.isTrusted("unknown"));
        assertFalse(resolver.isTrusted(""));
        assertFalse(resolver.isTrusted(null));
        assertNull(ClientIpResolver.literal("example.com"));
    }

    @Test
    void 带端口和方括号的写法() {
        assertTrue(resolver.isTrusted("10.0.0.5:51234"));
        assertTrue(resolver.isTrusted("[::1]:8080"));
        assertNotNull(ClientIpResolver.literal("fe80::1%eth0"), "去掉 IPv6 zone 后按地址判断");
    }

    @Test
    void 自定义网段_单个地址和非整字节前缀() {
        resolver.setTrustedProxies("203.0.113.7, 198.51.100.0/25, 2001:db8::/32");
        assertTrue(resolver.isTrusted("203.0.113.7"));
        assertFalse(resolver.isTrusted("203.0.113.8"));
        assertTrue(resolver.isTrusted("198.51.100.127"));
        assertFalse(resolver.isTrusted("198.51.100.128"));
        assertTrue(resolver.isTrusted("2001:db8:1::1"));
        assertFalse(resolver.isTrusted("10.0.0.1"), "自定义后不再包含默认网段");
    }

    @Test
    void 格式不对的网段被忽略_其他照常生效() {
        resolver.setTrustedProxies("not-a-cidr, 10.0.0.0/33, 192.168.0.0/16");
        assertTrue(resolver.isTrusted("192.168.1.1"));
        assertFalse(resolver.isTrusted("10.0.0.1"));
    }

    @Test
    void 全部信任时取XFF最左边_与旧版行为一致() {
        resolver.setTrustedProxies("0.0.0.0/0,::/0");
        assertEquals("1.2.3.4", resolve("8.8.8.8", "1.2.3.4, 9.9.9.9"));
    }

    @Test
    void XFF里的可信地址全部跳过后都可信_取最左边() {
        assertEquals("10.0.0.1", resolve("10.0.0.5", "10.0.0.1, 192.168.0.2"));
    }

    private String resolve(String remote, String xff) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(remote);
        request.addHeader("X-Forwarded-For", xff);
        return resolver.resolve(request);
    }
}
