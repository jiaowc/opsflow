package com.opsflow.integration.radius;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.util.StringUtils;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * RADIUS 登录配置（system_config 中 config_type = radius）。
 * <p>每台服务器的共享密钥在库里是 SecretCipher 密文（键 server.N.sharedSecret），这里保存解密后的明文，
 * 只在内存中使用，不返回给前端、不写日志。</p>
 */
@Data
public class RadiusSettings {

    public static final String CONFIG_TYPE = "radius";
    /** 「RADIUS 已做多因素，radius 账号跳过平台两步验证」，TwoFactorServiceImpl 直接读这个键 */
    public static final String KEY_SKIP_PLATFORM_TWO_FACTOR = "skipPlatformTwoFactor";

    public static final String DEFAULT_ROLE = "VIEWER";
    public static final String DEFAULT_NAS_IDENTIFIER = "opsflow";
    public static final int DEFAULT_PORT = 1812;
    public static final int DEFAULT_TIMEOUT_MS = 3000;
    /**
     * 最小 2000：要长于服务器回拒绝前的延迟（FreeRADIUS reject_delay 默认 1 秒），
     * 否则密码错误会被当成「服务不可用」，不计登录失败次数，锁定失效
     */
    public static final int MIN_TIMEOUT_MS = 2000;
    static final int MAX_TIMEOUT_MS = 10000;
    public static final int DEFAULT_RETRIES = 1;
    static final int MAX_RETRIES = 3;
    public static final int MAX_SERVERS = 5;
    static final int MAX_SECRET_LENGTH = 128;

    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9.:\\-]{1,253}");
    private static final Pattern NAS_IDENTIFIER = Pattern.compile("[\\x21-\\x7e]{1,64}");

    private boolean enabled;

    /** 按顺序尝试：前一台超时 / 响应校验失败才试下一台；收到明确的拒绝不再试 */
    private List<Server> servers = new ArrayList<>();

    /** 每次请求的等待时间 */
    private int timeoutMs = DEFAULT_TIMEOUT_MS;

    /** 每台服务器超时后重发的次数 */
    private int retries = DEFAULT_RETRIES;

    private String nasIdentifier = DEFAULT_NAS_IDENTIFIER;

    /** 可选，IPv4 */
    private String nasIpAddress;

    /** 首次登录自动建号（D3：默认开，同 LDAP） */
    private boolean autoCreateUser = true;

    /** 首次登录自动建号时赋予的角色编码；留空表示不分配角色 */
    private String defaultRole = DEFAULT_ROLE;

    /** 兼容旧服务器：允许响应不带 Message-Authenticator（有 BlastRADIUS 风险，默认关） */
    private boolean allowMissingMessageAuthenticator;

    /** D7：RADIUS 已做多因素时，radius 来源账号跳过平台两步验证（默认关） */
    private boolean skipPlatformTwoFactor;

    @Data
    @NoArgsConstructor
    public static class Server {
        private String host;
        private int port = DEFAULT_PORT;
        private String sharedSecret;

        public Server(String host, int port, String sharedSecret) {
            this.host = host;
            this.port = port;
            this.sharedSecret = sharedSecret;
        }

        /** host:port，用于日志、测试结果和按服务器沿用密钥 */
        public String label() {
            String h = host == null ? "" : host.trim();
            return (h.contains(":") ? "[" + h + "]" : h) + ":" + port;
        }

        boolean sameEndpoint(Server other) {
            return other != null && port == other.port && host != null && other.host != null
                    && host.trim().equalsIgnoreCase(other.host.trim());
        }

        @Override
        public String toString() {
            return "Server{" + label() + ", sharedSecret=" + (StringUtils.hasText(sharedSecret) ? "已设置" : "未设置") + "}";
        }
    }

    static String serverKey(int index, String field) {
        return "server." + index + "." + field;
    }

    /** 从库里的键值读出（共享密钥原样带出，由 RadiusConfigService 解密） */
    public static RadiusSettings fromMap(Map<String, String> values) {
        RadiusSettings s = new RadiusSettings();
        if (values == null) {
            return s;
        }
        s.enabled = Boolean.parseBoolean(trim(values.get("enabled")));
        s.timeoutMs = clamp(values.get("timeoutMs"), DEFAULT_TIMEOUT_MS, MIN_TIMEOUT_MS, MAX_TIMEOUT_MS);
        s.retries = clamp(values.get("retries"), DEFAULT_RETRIES, 0, MAX_RETRIES);
        String nas = trim(values.get("nasIdentifier"));
        s.nasIdentifier = StringUtils.hasText(nas) ? nas : DEFAULT_NAS_IDENTIFIER;
        s.nasIpAddress = trim(values.get("nasIpAddress"));
        s.autoCreateUser = !values.containsKey("autoCreateUser") || Boolean.parseBoolean(trim(values.get("autoCreateUser")));
        s.defaultRole = values.containsKey("defaultRole") ? trim(values.get("defaultRole")) : DEFAULT_ROLE;
        s.allowMissingMessageAuthenticator = Boolean.parseBoolean(trim(values.get("allowMissingMessageAuthenticator")));
        s.skipPlatformTwoFactor = Boolean.parseBoolean(trim(values.get(KEY_SKIP_PLATFORM_TWO_FACTOR)));
        for (int i = 0; i < MAX_SERVERS; i++) {
            String host = trim(values.get(serverKey(i, "host")));
            if (!StringUtils.hasText(host)) {
                continue;
            }
            s.servers.add(new Server(host, clamp(values.get(serverKey(i, "port")), DEFAULT_PORT, 1, 65535),
                    values.get(serverKey(i, "sharedSecret"))));
        }
        return s;
    }

    /** 不含共享密钥；不用的服务器槽位写空值，保存时清掉删除的服务器 */
    public Map<String, String> toMapWithoutSecrets() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("enabled", String.valueOf(enabled));
        m.put("timeoutMs", String.valueOf(timeoutMs));
        m.put("retries", String.valueOf(retries));
        m.put("nasIdentifier", nullToEmpty(nasIdentifier));
        m.put("nasIpAddress", nullToEmpty(nasIpAddress));
        m.put("autoCreateUser", String.valueOf(autoCreateUser));
        m.put("defaultRole", nullToEmpty(defaultRole));
        m.put("allowMissingMessageAuthenticator", String.valueOf(allowMissingMessageAuthenticator));
        m.put(KEY_SKIP_PLATFORM_TWO_FACTOR, String.valueOf(skipPlatformTwoFactor));
        for (int i = 0; i < MAX_SERVERS; i++) {
            Server server = i < servers.size() ? servers.get(i) : null;
            m.put(serverKey(i, "host"), server == null ? "" : nullToEmpty(trim(server.host)));
            m.put(serverKey(i, "port"), server == null ? "" : String.valueOf(server.port));
        }
        return m;
    }

    /** 结构问题（不管是否启用都不能保存）；没问题返回 null */
    public String validateStructure() {
        if (servers.size() > MAX_SERVERS) {
            return "RADIUS 服务器最多 " + MAX_SERVERS + " 台";
        }
        return null;
    }

    /** 校验能否用于连接；返回错误说明，没问题返回 null */
    public String validate() {
        String structure = validateStructure();
        if (structure != null) {
            return structure;
        }
        if (servers.isEmpty()) {
            return "请至少添加一台 RADIUS 服务器";
        }
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < servers.size(); i++) {
            Server server = servers.get(i);
            String n = "第 " + (i + 1) + " 台 RADIUS 服务器";
            String host = trim(server.host);
            if (!StringUtils.hasText(host)) {
                return n + "：请填写地址";
            }
            if (!HOST.matcher(host).matches()) {
                return n + "：地址只能是主机名或 IP，不能含空格、协议或路径";
            }
            if (server.port < 1 || server.port > 65535) {
                return n + "：端口必须在 1～65535 之间";
            }
            if (!StringUtils.hasText(server.sharedSecret)) {
                return n + "（" + server.label() + "）：请填写共享密钥（更换地址或端口后要重新填写）";
            }
            if (server.sharedSecret.length() > MAX_SECRET_LENGTH) {
                return n + "：共享密钥最长 " + MAX_SECRET_LENGTH + " 个字符";
            }
            if (!seen.add(host.toLowerCase(Locale.ROOT) + ":" + server.port)) {
                return n + "：和前面的服务器重复了（" + server.label() + "）";
            }
        }
        if (!NAS_IDENTIFIER.matcher(nullToEmpty(nasIdentifier)).matches()) {
            return "NAS-Identifier 只能是 1～64 个可见 ASCII 字符，不能含空格";
        }
        if (StringUtils.hasText(nasIpAddress) && parseIpv4(nasIpAddress) == null) {
            return "NAS-IP-Address 必须是 IPv4 地址，例如 10.0.0.8";
        }
        return null;
    }

    /** IPv4 字面量转 4 字节；不是 IPv4 字面量返回 null（不做 DNS 解析） */
    static byte[] parseIpv4(String value) {
        String v = trim(value);
        if (v == null || !v.matches("\\d{1,3}(\\.\\d{1,3}){3}")) {
            return null;
        }
        try {
            InetAddress a = InetAddress.getByName(v);
            return a instanceof Inet4Address ? a.getAddress() : null;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public String toString() {
        return "RadiusSettings{enabled=" + enabled + ", servers=" + servers + ", timeoutMs=" + timeoutMs
                + ", retries=" + retries + ", nasIdentifier=" + nasIdentifier + "}";
    }

    private static int clamp(String v, int def, int min, int max) {
        try {
            int n = Integer.parseInt(trim(v));
            return Math.max(min, Math.min(max, n));
        } catch (Exception e) {
            return def;
        }
    }

    static String trim(String v) {
        return v == null ? null : v.trim();
    }

    private static String nullToEmpty(String v) {
        return v == null ? "" : v;
    }
}
