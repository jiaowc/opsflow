package com.opsflow.integration.radius;

import com.opsflow.common.crypto.SecretCipher;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.service.SystemConfigService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * RADIUS 配置读写。共享密钥用 {@link SecretCipher} 加密存储，读接口只返回是否已设置。
 * <p>提交时共享密钥留空或为占位，表示沿用<strong>同一主机 + 端口</strong>已保存的密钥；换了地址或端口要重新填写，
 * 避免把旧密钥带到新服务器上。</p>
 */
@Slf4j
@Service
public class RadiusConfigService {

    /** 前端回显用的占位，提交回来时视为「不修改」 */
    public static final String SECRET_MASK = "******";

    @Autowired
    private SystemConfigService systemConfigService;

    /** 当前生效的配置（共享密钥已解密，仅内存使用） */
    public RadiusSettings load() {
        RadiusSettings settings = RadiusSettings.fromMap(systemConfigService.getByType(RadiusSettings.CONFIG_TYPE));
        for (RadiusSettings.Server server : settings.getServers()) {
            String enc = server.getSharedSecret();
            String plain = null;
            if (StringUtils.hasText(enc)) {
                try {
                    plain = SecretCipher.decrypt(enc);
                } catch (RuntimeException e) {
                    // 主密钥变了或密文损坏：当作未设置，需要重新填写
                    log.warn("RADIUS 服务器 {} 的共享密钥无法解密，请重新填写: {}", server.label(), e.getClass().getSimpleName());
                }
            }
            server.setSharedSecret(plain);
        }
        return settings;
    }

    /** 给前端的配置：不含共享密钥，只告诉是否已设置 */
    public Map<String, Object> view() {
        RadiusSettings s = load();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", s.isEnabled());
        List<Map<String, Object>> servers = new ArrayList<>();
        for (RadiusSettings.Server server : s.getServers()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("host", server.getHost());
            m.put("port", server.getPort());
            boolean has = StringUtils.hasText(server.getSharedSecret());
            m.put("hasSharedSecret", has);
            m.put("sharedSecret", has ? SECRET_MASK : "");
            servers.add(m);
        }
        out.put("servers", servers);
        out.put("timeoutMs", s.getTimeoutMs());
        Integer stored = storedTimeoutBelowMinimum();
        if (stored != null) {
            // 库里是低于下限的旧值：已按下限生效，页面提示原值，保存一次后改为下限
            out.put("storedTimeoutMs", stored);
        }
        out.put("retries", s.getRetries());
        out.put("nasIdentifier", s.getNasIdentifier());
        out.put("nasIpAddress", s.getNasIpAddress() == null ? "" : s.getNasIpAddress());
        out.put("autoCreateUser", s.isAutoCreateUser());
        out.put("defaultRole", s.getDefaultRole() == null ? "" : s.getDefaultRole());
        out.put("allowMissingMessageAuthenticator", s.isAllowMissingMessageAuthenticator());
        out.put(RadiusSettings.KEY_SKIP_PLATFORM_TWO_FACTOR, s.isSkipPlatformTwoFactor());
        return out;
    }

    /** 库里保存的超时小于下限时返回原值，否则 null */
    private Integer storedTimeoutBelowMinimum() {
        String raw = systemConfigService.get(RadiusSettings.CONFIG_TYPE, "timeoutMs");
        try {
            int v = Integer.parseInt(raw == null ? "" : raw.trim());
            return v < RadiusSettings.MIN_TIMEOUT_MS ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 把表单合并到已保存的配置上（不落库）。表单不带 servers 时服务器列表不变。
     *
     * @throws BusinessException 服务器格式明显不对（如端口不是数字）
     */
    public RadiusSettings merge(Map<String, Object> form) {
        RadiusSettings current = load();
        Map<String, String> values = new HashMap<>(current.toMapWithoutSecrets());
        if (form != null) {
            for (Map.Entry<String, Object> e : form.entrySet()) {
                if (e.getValue() != null && values.containsKey(e.getKey()) && !e.getKey().startsWith("server.")) {
                    values.put(e.getKey(), String.valueOf(e.getValue()));
                }
            }
        }
        RadiusSettings merged = RadiusSettings.fromMap(values);
        merged.setServers(current.getServers());
        if (form != null && form.get("servers") instanceof List) {
            merged.setServers(mergeServers((List<?>) form.get("servers"), current.getServers()));
        }
        return merged;
    }

    private List<RadiusSettings.Server> mergeServers(List<?> submitted, List<RadiusSettings.Server> saved) {
        List<RadiusSettings.Server> out = new ArrayList<>();
        for (Object item : submitted) {
            if (!(item instanceof Map)) {
                throw new BusinessException("RADIUS 服务器格式不对");
            }
            Map<?, ?> m = (Map<?, ?>) item;
            RadiusSettings.Server server = new RadiusSettings.Server();
            server.setHost(m.get("host") == null ? null : String.valueOf(m.get("host")).trim());
            Object port = m.get("port");
            if (port != null && StringUtils.hasText(String.valueOf(port))) {
                try {
                    server.setPort(Integer.parseInt(String.valueOf(port).trim()));
                } catch (NumberFormatException e) {
                    throw new BusinessException("RADIUS 服务器端口必须是数字：" + port);
                }
            }
            String secret = m.get("sharedSecret") == null ? "" : String.valueOf(m.get("sharedSecret"));
            if (!secret.isEmpty() && !SECRET_MASK.equals(secret)) {
                server.setSharedSecret(secret);
            } else {
                saved.stream().filter(server::sameEndpoint).findFirst()
                        .ifPresent(old -> server.setSharedSecret(old.getSharedSecret()));
            }
            out.add(server);
        }
        return out;
    }

    /** 保存；启用状态下要求配置完整 */
    public RadiusSettings save(Map<String, Object> form) {
        RadiusSettings merged = merge(form);
        String err = merged.isEnabled() ? merged.validate() : merged.validateStructure();
        if (err != null) {
            throw new BusinessException(err);
        }
        Map<String, String> values = merged.toMapWithoutSecrets();
        for (int i = 0; i < RadiusSettings.MAX_SERVERS; i++) {
            RadiusSettings.Server server = i < merged.getServers().size() ? merged.getServers().get(i) : null;
            values.put(RadiusSettings.serverKey(i, "sharedSecret"),
                    server != null && StringUtils.hasText(server.getSharedSecret()) ? SecretCipher.encrypt(server.getSharedSecret()) : "");
        }
        systemConfigService.saveBatch(RadiusSettings.CONFIG_TYPE, values);
        return merged;
    }
}
