package com.opsflow.web.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 取请求的客户端 IP：只有直接连进来的地址在可信代理网段（{@code opsflow.security.trusted-proxies}）内时，才看转发头。
 * <ul>
 *   <li>连接地址不可信：直接用它，忽略 X-Forwarded-For、X-Real-IP（客户端可以随便填）；</li>
 *   <li>连接地址可信：X-Forwarded-For 从右往左跳过可信地址，取第一个不可信的；全部可信时取最左边的；
 *       没有 X-Forwarded-For 时用 X-Real-IP；都没有时用连接地址。</li>
 * </ul>
 * 网段只认 IP 字面量，不做 DNS 解析；配置成空串表示不信任任何代理。
 */
@Component
public class ClientIpResolver {

    /** 默认信任本机和内网网段（Docker、K8s Ingress、内网 Nginx 等反向代理） */
    public static final String DEFAULT_TRUSTED_PROXIES =
            "127.0.0.0/8,::1/128,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,fc00::/7";

    private static final Logger log = LoggerFactory.getLogger(ClientIpResolver.class);
    private static final Pattern IPV4 = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");
    private static final Pattern IPV6 = Pattern.compile("^[0-9a-fA-F:.]*:[0-9a-fA-F:.]*$");

    private volatile List<Cidr> trustedProxies = parse(DEFAULT_TRUSTED_PROXIES);

    @Value("${opsflow.security.trusted-proxies:" + DEFAULT_TRUSTED_PROXIES + "}")
    public void setTrustedProxies(String csv) {
        this.trustedProxies = parse(csv);
    }

    public String resolve(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        if (!isTrusted(remote)) {
            return remote;
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            List<String> hops = new ArrayList<>();
            for (String part : forwarded.split(",")) {
                if (StringUtils.hasText(part)) {
                    hops.add(part.trim());
                }
            }
            for (int i = hops.size() - 1; i >= 0; i--) {
                if (!isTrusted(hops.get(i))) {
                    return hops.get(i);
                }
            }
            if (!hops.isEmpty()) {
                return hops.get(0);
            }
        }
        String realIp = request.getHeader("X-Real-IP");
        if (StringUtils.hasText(realIp)) {
            return realIp.trim();
        }
        return remote;
    }

    /** 地址是否在可信代理网段内；不是 IP 字面量的一律不可信 */
    public boolean isTrusted(String address) {
        InetAddress ip = literal(address);
        if (ip == null) {
            return false;
        }
        for (Cidr cidr : trustedProxies) {
            if (cidr.contains(ip)) {
                return true;
            }
        }
        return false;
    }

    private static List<Cidr> parse(String csv) {
        if (!StringUtils.hasText(csv)) {
            return Collections.emptyList();
        }
        List<Cidr> out = new ArrayList<>();
        for (String item : csv.split(",")) {
            String s = item.trim();
            if (s.isEmpty()) {
                continue;
            }
            Cidr cidr = Cidr.parse(s);
            if (cidr == null) {
                log.warn("opsflow.security.trusted-proxies 里的网段格式不对，已忽略: {}", s);
            } else {
                out.add(cidr);
            }
        }
        return Collections.unmodifiableList(out);
    }

    /**
     * 把 IP 字面量转成地址，不做 DNS 解析。接受 {@code 1.2.3.4}、{@code 1.2.3.4:5678}、{@code ::1}、{@code [::1]:80}，
     * 去掉 IPv6 的 zone（{@code %eth0}）；其他返回 null。
     */
    static InetAddress literal(String address) {
        if (address == null) {
            return null;
        }
        String s = address.trim();
        if (s.startsWith("[")) {
            int end = s.indexOf(']');
            if (end < 0) {
                return null;
            }
            s = s.substring(1, end);
        } else if (s.indexOf(':') > 0 && s.indexOf(':') == s.lastIndexOf(':') && s.indexOf('.') > 0) {
            // IPv4 带端口
            s = s.substring(0, s.indexOf(':'));
        }
        int zone = s.indexOf('%');
        if (zone >= 0) {
            s = s.substring(0, zone);
        }
        if (!IPV4.matcher(s).matches() && !IPV6.matcher(s).matches()) {
            return null;
        }
        try {
            return InetAddress.getByName(s);
        } catch (UnknownHostException e) {
            return null;
        }
    }

    /** 一个网段：地址 + 前缀长度，IPv4、IPv6 分开比较 */
    static final class Cidr {
        private final byte[] network;
        private final int prefix;

        private Cidr(byte[] network, int prefix) {
            this.network = network;
            this.prefix = prefix;
        }

        static Cidr parse(String text) {
            int slash = text.indexOf('/');
            InetAddress ip = literal(slash < 0 ? text : text.substring(0, slash));
            if (ip == null) {
                return null;
            }
            int bits = ip.getAddress().length * 8;
            int prefix = bits;
            if (slash >= 0) {
                try {
                    prefix = Integer.parseInt(text.substring(slash + 1).trim());
                } catch (NumberFormatException e) {
                    return null;
                }
                if (prefix < 0 || prefix > bits) {
                    return null;
                }
            }
            return new Cidr(ip.getAddress(), prefix);
        }

        boolean contains(InetAddress ip) {
            byte[] addr = ip.getAddress();
            if (addr.length != network.length) {
                return false;
            }
            int full = prefix / 8;
            for (int i = 0; i < full; i++) {
                if (addr[i] != network[i]) {
                    return false;
                }
            }
            int rest = prefix % 8;
            if (rest == 0) {
                return true;
            }
            int mask = (0xFF << (8 - rest)) & 0xFF;
            return (addr[full] & mask) == (network[full] & mask);
        }
    }
}
