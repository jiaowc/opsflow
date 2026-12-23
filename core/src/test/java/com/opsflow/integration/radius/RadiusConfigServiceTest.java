package com.opsflow.integration.radius;

import com.opsflow.common.crypto.SecretCipher;
import com.opsflow.common.exception.BusinessException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** RADIUS 配置：存 system_config（type radius），共享密钥用主密钥加密，读接口只回是否已设置 */
public class RadiusConfigServiceTest {

    private RadiusConfigService service;
    private InMemorySystemConfig config;

    @BeforeAll
    static void key() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        ReflectionTestUtils.invokeMethod(SecretCipher.class, "useKeyForTest", (Object) key);
    }

    @AfterAll
    static void resetKey() {
        ReflectionTestUtils.invokeMethod(SecretCipher.class, "useKeyForTest", (Object) null);
    }

    @BeforeEach
    void setUp() {
        config = new InMemorySystemConfig();
        service = new RadiusConfigService();
        ReflectionTestUtils.setField(service, "systemConfigService", config);
    }

    public static Map<String, Object> server(String host, Object port, String secret) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("host", host);
        m.put("port", port);
        if (secret != null) {
            m.put("sharedSecret", secret);
        }
        return m;
    }

    @SafeVarargs
    static Map<String, Object> form(boolean enabled, Map<String, Object>... servers) {
        Map<String, Object> f = new HashMap<>();
        f.put("enabled", enabled);
        f.put("servers", new ArrayList<>(Arrays.asList(servers)));
        return f;
    }

    @Test
    void defaultsMatchTheAgreedDecisions() {
        RadiusSettings s = service.load();
        assertFalse(s.isEnabled());
        assertTrue(s.isAutoCreateUser(), "D3：RADIUS 首次登录自动建号默认开");
        assertEquals("VIEWER", s.getDefaultRole());
        assertFalse(s.isSkipPlatformTwoFactor(), "D7：跳过平台两步验证默认关");
        assertFalse(s.isAllowMissingMessageAuthenticator(), "BlastRADIUS：默认要求响应带 Message-Authenticator");
        assertEquals(3000, s.getTimeoutMs());
        assertEquals(1, s.getRetries());
        assertEquals("opsflow", s.getNasIdentifier());
        assertTrue(s.getServers().isEmpty());
    }

    @Test
    void sharedSecretIsEncryptedAtRestAndMaskedInView() {
        service.save(form(true, server("radius1.example.com", 1812, "secret-one-0123456789")));

        String stored = config.get("radius", "server.0.sharedSecret");
        assertTrue(SecretCipher.isEncrypted(stored), stored);
        assertEquals("secret-one-0123456789", service.load().getServers().get(0).getSharedSecret());

        Map<String, Object> view = service.view();
        assertFalse(view.toString().contains("secret-one"), view.toString());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> servers = (List<Map<String, Object>>) view.get("servers");
        assertEquals(true, servers.get(0).get("hasSharedSecret"));
        assertEquals(RadiusConfigService.SECRET_MASK, servers.get(0).get("sharedSecret"));
    }

    @Test
    void maskOrBlankKeepsTheSecretOfTheSameHostAndPort() {
        service.save(form(true, server("r1.example.com", 1812, "secret-one-0123456789"),
                server("r2.example.com", 1812, "secret-two-0123456789")));

        // 调换顺序、提交占位或留空：按 主机+端口 沿用原密钥
        service.save(form(true, server("R2.example.com", 1812, RadiusConfigService.SECRET_MASK),
                server("r1.example.com", "1812", "")));
        List<RadiusSettings.Server> servers = service.load().getServers();
        assertEquals("R2.example.com", servers.get(0).getHost());
        assertEquals("secret-two-0123456789", servers.get(0).getSharedSecret());
        assertEquals("secret-one-0123456789", servers.get(1).getSharedSecret());
    }

    @Test
    void changingHostOrPortRequiresTheSecretAgain() {
        service.save(form(true, server("r1.example.com", 1812, "secret-one-0123456789")));
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.save(form(true, server("r9.example.com", 1812, ""))));
        assertTrue(e.getMessage().contains("共享密钥"), e.getMessage());
        assertEquals("r1.example.com", service.load().getServers().get(0).getHost(), "失败时不写入");
    }

    @Test
    void removedServersAreCleared() {
        service.save(form(true, server("r1.example.com", 1812, "secret-one-0123456789"),
                server("r2.example.com", 1813, "secret-two-0123456789")));
        service.save(form(true, server("r1.example.com", 1812, null)));
        assertEquals(1, service.load().getServers().size());
        assertTrue(config.get("radius", "server.1.host") == null || config.get("radius", "server.1.host").isEmpty());
        assertTrue(config.get("radius", "server.1.sharedSecret") == null || config.get("radius", "server.1.sharedSecret").isEmpty());
    }

    @Test
    void formWithoutServersKeepsThem() {
        service.save(form(true, server("r1.example.com", 1812, "secret-one-0123456789")));
        Map<String, Object> f = new HashMap<>();
        f.put("timeoutMs", 2000);
        service.save(f);
        RadiusSettings s = service.load();
        assertEquals(1, s.getServers().size());
        assertEquals(2000, s.getTimeoutMs());
        assertTrue(s.isEnabled());
    }

    @Test
    void enablingRequiresACompleteConfiguration() {
        assertThrows(BusinessException.class, () -> service.save(form(true)), "至少一台服务器");
        assertThrows(BusinessException.class, () -> service.save(form(true, server("r1 bad", 1812, "s"))));
        assertThrows(BusinessException.class, () -> service.save(form(true, server("r1.example.com", 70000, "s"))));
        assertThrows(BusinessException.class, () -> service.save(form(true, server("r1.example.com", 1812, "s"),
                server("R1.example.com", 1812, "t"))), "重复的服务器");
        Map<String, Object> badNas = form(true, server("r1.example.com", 1812, "s"));
        badNas.put("nasIpAddress", "not-an-ip");
        assertThrows(BusinessException.class, () -> service.save(badNas));
        assertFalse(service.load().isEnabled());
        // 未启用时可以先存半成品
        service.save(form(false, server("r1.example.com", 1812, null)));
        assertEquals("r1.example.com", service.load().getServers().get(0).getHost());
    }

    @Test
    void atMostFiveServers() {
        @SuppressWarnings("unchecked")
        Map<String, Object>[] six = new Map[6];
        for (int i = 0; i < 6; i++) {
            six[i] = server("r" + i + ".example.com", 1812, "secret");
        }
        assertThrows(BusinessException.class, () -> service.save(form(false, six)));
    }

    @Test
    void timeoutAndRetriesAreClamped() {
        Map<String, Object> f = new HashMap<>();
        f.put("timeoutMs", 50);
        f.put("retries", 99);
        service.save(f);
        assertEquals(2000, service.load().getTimeoutMs(), "最小超时 2000：要长于服务器的拒绝延迟（FreeRADIUS reject_delay 默认 1 秒）");
        assertEquals(3, service.load().getRetries());
    }

    @Test
    void storedTimeoutBelowTheMinimumIsRaisedOnReadAndReported() {
        // 兼容：库里已有小于 2000 的值时不拦登录，按 2000 生效，页面提示原值；保存一次后改成 2000
        service.save(form(false, server("r1.example.com", 1812, "secret-one-0123456789")));
        config.save("radius", "timeoutMs", "1000", null);

        assertEquals(2000, service.load().getTimeoutMs());
        Map<String, Object> view = service.view();
        assertEquals(2000, view.get("timeoutMs"));
        assertEquals(1000, view.get("storedTimeoutMs"));

        service.save(new HashMap<>());
        assertEquals("2000", config.get("radius", "timeoutMs"));
        assertFalse(service.view().containsKey("storedTimeoutMs"));
    }

    @Test
    void undecryptableSecretIsTreatedAsUnset() {
        service.save(form(false, server("r1.example.com", 1812, "secret-one-0123456789")));
        config.save("radius", "server.0.sharedSecret", "enc:v1:broken", null);
        assertNull(service.load().getServers().get(0).getSharedSecret());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> servers = (List<Map<String, Object>>) service.view().get("servers");
        assertEquals(false, servers.get(0).get("hasSharedSecret"));
    }
}
