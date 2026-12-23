package com.opsflow.integration.oidc;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.common.crypto.SecretFieldMerger;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.LoginProviderMapper;
import com.opsflow.dao.model.LoginProvider;
import com.opsflow.spi.LoginEntry;
import com.opsflow.spi.LoginEntryProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * OIDC 身份源的增删改查（表 login_provider，type=oidc），也是登录页 OIDC 入口的提供方。
 * <ul>
 *   <li>id、code、name、enabled、sortOrder 是表的列，其余配置是 config 里的 JSON；</li>
 *   <li>Client Secret 用 {@link SecretFieldMerger} 的规则：加密存储、读接口只给掩码、提交留空或掩码表示不修改、
 *       {@code clearClientSecret=true} 清空；</li>
 *   <li>标识创建后不能改（外部身份按 {@code oidc:<code>} 对应账号）。</li>
 * </ul>
 */
@Slf4j
@Service
public class OidcProviderService implements LoginEntryProvider {

    static final String KEY_SECRET = "clientSecret";
    static final String KEY_CLEAR_SECRET = "clearClientSecret";
    /** 表的列，不放进 config JSON */
    private static final Set<String> COLUMNS = new HashSet<>(Arrays.asList("id", "code", "name", "enabled", "sortOrder"));

    private static final ObjectMapper JSON = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    @Autowired
    private LoginProviderMapper mapper;

    /** 全部 OIDC 身份源（给管理页，不含明文密钥），按排序号、id */
    public List<Map<String, Object>> list() {
        return rows().stream().map(this::toSettings).map(OidcProviderService::view).collect(Collectors.toList());
    }

    /** 按 id 读（Client Secret 已解密，只在内存用）；不存在时抛业务异常 */
    public OidcSettings load(Long id) {
        LoginProvider row = id != null ? mapper.selectById(id) : null;
        if (row == null || !OidcSettings.TYPE.equals(row.getType())) {
            throw new BusinessException("身份源不存在");
        }
        return toSettings(row);
    }

    /** 按标识找 OIDC 身份源（Client Secret 已解密）；没有返回 null */
    public OidcSettings findByCode(String code) {
        if (code == null) {
            return null;
        }
        return rows().stream().filter(r -> code.equals(r.getCode())).findFirst().map(this::toSettings).orElse(null);
    }

    public Map<String, Object> create(Map<String, Object> form) {
        OidcSettings s = merge(null, form);
        check(s, null);
        LoginProvider row = new LoginProvider();
        row.setType(OidcSettings.TYPE);
        fill(row, s);
        row.setCreateTime(LocalDateTime.now());
        mapper.insert(row);
        s.setId(row.getId());
        log.info("新建 OIDC 身份源: code={}, enabled={}", s.getCode(), s.isEnabled());
        return view(s);
    }

    public Map<String, Object> update(Long id, Map<String, Object> form) {
        OidcSettings current = load(id);
        Object code = form != null ? form.get("code") : null;
        if (code != null && !String.valueOf(code).equals(current.getCode())) {
            throw new BusinessException("标识创建后不能修改（已绑定的账号按它对应）");
        }
        OidcSettings s = merge(id, form);
        check(s, id);
        LoginProvider row = mapper.selectById(id);
        fill(row, s);
        mapper.updateById(row);
        log.info("修改 OIDC 身份源: code={}, enabled={}", s.getCode(), s.isEnabled());
        return view(s);
    }

    public void delete(Long id) {
        OidcSettings s = load(id);
        mapper.deleteById(id);
        log.info("删除 OIDC 身份源: code={}（已绑定的外部身份保留，用同一标识重建后恢复对应）", s.getCode());
    }

    /**
     * 把表单合并到已保存的配置上（不落库，测试连接也用它）：表单里没带的项沿用已保存的，新建时用默认值。
     *
     * @param id 已有身份源的 id，新建时为 null
     */
    public OidcSettings merge(Long id, Map<String, Object> form) {
        OidcSettings current = id != null ? load(id) : new OidcSettings();
        Map<String, Object> values = JSON.convertValue(current, new TypeReference<Map<String, Object>>() { });
        if (form != null) {
            for (Map.Entry<String, Object> e : form.entrySet()) {
                String key = e.getKey();
                if (values.containsKey(key) && !"id".equals(key) && !KEY_SECRET.equals(key)) {
                    values.put(key, e.getValue() instanceof String ? ((String) e.getValue()).trim() : e.getValue());
                }
            }
        }
        OidcSettings merged;
        try {
            merged = JSON.convertValue(values, OidcSettings.class);
        } catch (IllegalArgumentException e) {
            throw new BusinessException("配置格式不对：" + e.getMessage());
        }
        merged.setId(current.getId());
        if (id != null) {
            merged.setCode(current.getCode());
        }
        merged.setClientSecret(form == null ? current.getClientSecret()
                : SecretFieldMerger.merge(form.get(KEY_SECRET), current.getClientSecret(),
                Boolean.parseBoolean(String.valueOf(form.get(KEY_CLEAR_SECRET)))));
        applyDefaults(merged);
        return merged;
    }

    /** 有默认值的文字项留空时用默认值（页面上这些框留空、只显示占位）；默认角色留空表示不分配，不在此列 */
    private static void applyDefaults(OidcSettings s) {
        OidcSettings d = new OidcSettings();
        if (!StringUtils.hasText(s.getScopes())) {
            s.setScopes(d.getScopes());
        }
        if (!StringUtils.hasText(s.getUsernameClaim())) {
            s.setUsernameClaim(d.getUsernameClaim());
        }
        if (!StringUtils.hasText(s.getNameClaim())) {
            s.setNameClaim(d.getNameClaim());
        }
        if (!StringUtils.hasText(s.getEmailClaim())) {
            s.setEmailClaim(d.getEmailClaim());
        }
        if (!StringUtils.hasText(s.getClientAuthMethod())) {
            s.setClientAuthMethod(d.getClientAuthMethod());
        }
    }

    /** 登录页入口：启用且配置完整的身份源，按排序号；可自助绑定 */
    @Override
    public List<LoginEntry> loginEntries() {
        return rows().stream()
                .map(this::toSettings)
                .filter(OidcSettings::isReady)
                .map(s -> LoginEntry.of(s.identityProvider(), OidcSettings.TYPE,
                        "/api/auth/oidc/" + s.getCode() + "/login", s.getSortOrder())
                        .label(s.getName().trim())
                        .bindable(true))
                .collect(Collectors.toList());
    }

    /** 给管理页的形态：不含明文密钥，只告诉是否已设置 */
    static Map<String, Object> view(OidcSettings s) {
        Map<String, Object> out = new LinkedHashMap<>(JSON.convertValue(s, new TypeReference<Map<String, Object>>() { }));
        out.put(KEY_SECRET, SecretFieldMerger.mask(s.getClientSecret()));
        out.put("hasClientSecret", StringUtils.hasText(s.getClientSecret()));
        out.put("identityProvider", s.identityProvider());
        out.put("ready", s.isReady());
        return out;
    }

    private void check(OidcSettings s, Long selfId) {
        String err = s.validate();
        if (err != null) {
            throw new BusinessException(err);
        }
        boolean taken = rows().stream()
                .anyMatch(r -> s.getCode().equals(r.getCode()) && !Objects.equals(r.getId(), selfId));
        if (taken) {
            throw new BusinessException("标识 " + s.getCode() + " 已被其他身份源使用");
        }
    }

    private static void fill(LoginProvider row, OidcSettings s) {
        row.setCode(s.getCode());
        row.setName(s.getName().trim());
        row.setEnabled(s.isEnabled() ? 1 : 0);
        row.setSortOrder(s.getSortOrder());
        Map<String, Object> config = JSON.convertValue(s, new TypeReference<Map<String, Object>>() { });
        COLUMNS.forEach(config::remove);
        config.put(KEY_SECRET, SecretFieldMerger.encryptOrEmpty(s.getClientSecret()));
        try {
            row.setConfig(JSON.writeValueAsString(config));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("OIDC 配置序列化失败", e);
        }
        row.setUpdateTime(LocalDateTime.now());
    }

    private OidcSettings toSettings(LoginProvider row) {
        OidcSettings s;
        try {
            Map<String, Object> config = StringUtils.hasText(row.getConfig())
                    ? JSON.readValue(row.getConfig(), new TypeReference<Map<String, Object>>() { })
                    : new LinkedHashMap<>();
            Object secret = config.remove(KEY_SECRET);
            s = JSON.convertValue(config, OidcSettings.class);
            s.setClientSecret(SecretFieldMerger.decryptQuietly(secret != null ? String.valueOf(secret) : null,
                    "OIDC 身份源 " + row.getCode() + " 的 Client Secret"));
        } catch (Exception e) {
            log.warn("OIDC 身份源 {} 的配置无法解析，按默认值处理: {}", row.getCode(), e.getMessage());
            s = new OidcSettings();
        }
        applyDefaults(s);
        s.setId(row.getId());
        s.setCode(row.getCode());
        s.setName(row.getName());
        s.setEnabled(row.getEnabled() != null && row.getEnabled() == 1);
        s.setSortOrder(row.getSortOrder() != null ? row.getSortOrder() : 0);
        return s;
    }

    private List<LoginProvider> rows() {
        return mapper.selectList(new QueryWrapper<LoginProvider>().eq("type", OidcSettings.TYPE)).stream()
                .filter(r -> OidcSettings.TYPE.equals(r.getType()))
                .sorted(Comparator.comparing((LoginProvider r) -> r.getSortOrder() != null ? r.getSortOrder() : 0)
                        .thenComparing(r -> r.getId() != null ? r.getId() : 0L))
                .collect(Collectors.toList());
    }
}
