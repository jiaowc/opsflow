package com.opsflow.integration.oidc;

import com.opsflow.common.crypto.SecretCipher;
import com.opsflow.common.crypto.SecretFieldMerger;
import com.opsflow.common.crypto.TestSecretKey;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.LoginProviderMapper;
import com.opsflow.dao.model.LoginProvider;
import com.opsflow.spi.LoginEntry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * OIDC 身份源的配置（存 login_provider，type=oidc）：校验、Client Secret 加密和掩码、
 * 登录页入口（只给启用且配置完整的，可自助绑定，标识 oidc:<code>）。
 */
class OidcProviderServiceTest {

    private final List<LoginProvider> rows = new ArrayList<>();
    private final AtomicLong ids = new AtomicLong();
    private final OidcProviderService service = new OidcProviderService();

    @BeforeEach
    void setUp() {
        TestSecretKey.use();
        LoginProviderMapper mapper = mock(LoginProviderMapper.class);
        when(mapper.selectList(any())).thenAnswer(inv -> new ArrayList<>(rows));
        when(mapper.selectById(any())).thenAnswer(inv -> rows.stream()
                .filter(r -> r.getId().equals(inv.getArgument(0))).findFirst().orElse(null));
        when(mapper.insert(any(LoginProvider.class))).thenAnswer(inv -> {
            LoginProvider p = inv.getArgument(0);
            p.setId(ids.incrementAndGet());
            rows.add(p);
            return 1;
        });
        when(mapper.updateById(any(LoginProvider.class))).thenAnswer(inv -> {
            LoginProvider p = inv.getArgument(0);
            rows.replaceAll(r -> r.getId().equals(p.getId()) ? p : r);
            return 1;
        });
        when(mapper.deleteById(any(Long.class))).thenAnswer(inv -> {
            rows.removeIf(r -> r.getId().equals(inv.getArgument(0)));
            return 1;
        });
        ReflectionTestUtils.setField(service, "mapper", mapper);
    }

    @AfterEach
    void tearDown() {
        TestSecretKey.clear();
    }

    private static Map<String, Object> form() {
        Map<String, Object> f = new HashMap<>();
        f.put("code", "kc");
        f.put("name", "公司统一登录");
        f.put("enabled", true);
        f.put("issuer", "https://sso.example.com/realms/corp");
        f.put("clientId", "opsflow");
        f.put("clientSecret", "s3cret");
        f.put("redirectUri", "https://opsflow.example.com/api/auth/oidc/kc/callback");
        return f;
    }

    // ---------- 新建与校验 ----------

    @Test
    void 新建_有默认值_ClientSecret加密存储() {
        Map<String, Object> view = service.create(form());
        LoginProvider row = rows.get(0);
        assertEquals("oidc", row.getType());
        assertEquals("kc", row.getCode());
        assertEquals("公司统一登录", row.getName());
        assertEquals(1, row.getEnabled());
        assertFalse(row.getConfig().contains("s3cret"), row.getConfig());
        assertTrue(row.getConfig().contains(SecretCipher.PREFIX), row.getConfig());

        OidcSettings s = service.findByCode("kc");
        assertEquals("s3cret", s.getClientSecret());
        assertEquals("openid profile email", s.getScopes());
        assertEquals("client_secret_basic", s.getClientAuthMethod());
        assertEquals("preferred_username", s.getUsernameClaim());
        assertEquals("name", s.getNameClaim());
        assertEquals("email", s.getEmailClaim());
        assertTrue(s.isDiscovery());
        assertFalse(s.isAutoCreateUser());
        assertEquals("VIEWER", s.getAutoCreateRole());
        assertFalse(s.isLinkByEmail());
        assertFalse(s.isRpLogout());
        assertEquals("oidc:kc", s.identityProvider());

        assertEquals(SecretFieldMerger.MASK, view.get("clientSecret"));
        assertEquals(true, view.get("hasClientSecret"));
    }

    @Test
    void 标识只能用小写字母数字和横线_最长24_不能重复() {
        for (String bad : new String[]{"", "KC", "k_c", "-kc", "k:c", "abcdefghijklmnopqrstuvwxy"}) {
            Map<String, Object> f = form();
            f.put("code", bad);
            BusinessException e = assertThrows(BusinessException.class, () -> service.create(f), bad);
            assertTrue(e.getMessage().contains("标识"), e.getMessage());
        }
        service.create(form());
        BusinessException dup = assertThrows(BusinessException.class, () -> service.create(form()));
        assertEquals("标识 kc 已被其他身份源使用", dup.getMessage());
    }

    @Test
    void 启用时必填项要齐全() {
        String[][] cases = {
                {"name", "请填写显示名"},
                {"issuer", "请填写 Issuer"},
                {"clientId", "请填写 Client ID"},
                {"clientSecret", "请填写 Client Secret"},
                {"redirectUri", "请填写回调地址"}};
        for (String[] c : cases) {
            Map<String, Object> f = form();
            f.put(c[0], "");
            assertEquals(c[1], assertThrows(BusinessException.class, () -> service.create(f)).getMessage());
        }
    }

    @Test
    void 停用时可以先存半成品_但显示名必填() {
        Map<String, Object> f = form();
        f.put("enabled", false);
        f.put("issuer", "");
        f.put("clientSecret", "");
        service.create(f);
        assertEquals(1, rows.size());
    }

    @Test
    void 地址必须是http或https完整地址() {
        Map<String, Object> f = form();
        f.put("issuer", "sso.example.com");
        assertEquals("Issuer 必须是 http:// 或 https:// 开头的完整地址",
                assertThrows(BusinessException.class, () -> service.create(f)).getMessage());
        Map<String, Object> g = form();
        g.put("redirectUri", "javascript:alert(1)");
        assertEquals("回调地址必须是 http:// 或 https:// 开头的完整地址",
                assertThrows(BusinessException.class, () -> service.create(g)).getMessage());
    }

    @Test
    void 不用发现文档时要手填授权_令牌和JWKS地址() {
        Map<String, Object> f = form();
        f.put("discovery", false);
        assertEquals("不使用发现文档时，要填写授权地址、令牌地址和 JWKS 地址",
                assertThrows(BusinessException.class, () -> service.create(f)).getMessage());
        f.put("authorizationEndpoint", "https://sso.example.com/auth");
        f.put("tokenEndpoint", "https://sso.example.com/token");
        f.put("jwksUri", "https://sso.example.com/certs");
        service.create(f);
    }

    @Test
    void 客户端认证方式只能是basic或post() {
        Map<String, Object> f = form();
        f.put("clientAuthMethod", "private_key_jwt");
        assertEquals("客户端认证方式只支持 client_secret_basic、client_secret_post",
                assertThrows(BusinessException.class, () -> service.create(f)).getMessage());
    }

    @Test
    void 留空的Scope_claim名和认证方式用默认值_默认角色留空表示不分配() {
        Map<String, Object> f = form();
        f.put("scopes", "");
        f.put("usernameClaim", " ");
        f.put("nameClaim", "");
        f.put("emailClaim", "");
        f.put("clientAuthMethod", "");
        f.put("autoCreateRole", "");
        service.create(f);
        OidcSettings s = service.findByCode("kc");
        assertEquals("openid profile email", s.getScopes());
        assertEquals("preferred_username", s.getUsernameClaim());
        assertEquals("name", s.getNameClaim());
        assertEquals("email", s.getEmailClaim());
        assertEquals("client_secret_basic", s.getClientAuthMethod());
        assertEquals("", s.getAutoCreateRole());
    }

    // ---------- 修改 ----------

    @Test
    void 修改_ClientSecret留空或掩码沿用_勾清除才清空() {
        Long id = ((Number) service.create(form()).get("id")).longValue();
        Map<String, Object> f = form();
        f.put("clientSecret", SecretFieldMerger.MASK);
        f.put("name", "新名字");
        service.update(id, f);
        assertEquals("s3cret", service.findByCode("kc").getClientSecret());
        assertEquals("新名字", service.findByCode("kc").getName());

        f.put("clientSecret", "");
        f.put("enabled", false);
        f.put("clearClientSecret", true);
        service.update(id, f);
        assertNull(service.findByCode("kc").getClientSecret());
    }

    @Test
    void 标识创建后不能修改() {
        Long id = ((Number) service.create(form()).get("id")).longValue();
        Map<String, Object> f = form();
        f.put("code", "other");
        assertEquals("标识创建后不能修改（已绑定的账号按它对应）",
                assertThrows(BusinessException.class, () -> service.update(id, f)).getMessage());
    }

    @Test
    void 不存在的身份源() {
        assertEquals("身份源不存在", assertThrows(BusinessException.class, () -> service.update(99L, form())).getMessage());
        assertEquals("身份源不存在", assertThrows(BusinessException.class, () -> service.delete(99L)).getMessage());
    }

    // ---------- 列表与登录页入口 ----------

    @Test
    void 列表不带明文密钥() {
        service.create(form());
        List<Map<String, Object>> list = service.list();
        assertEquals(1, list.size());
        assertEquals(SecretFieldMerger.MASK, list.get(0).get("clientSecret"));
        assertFalse(list.get(0).toString().contains("s3cret"));
    }

    @Test
    void 登录页入口_只给启用且完整的_按排序号_可自助绑定() {
        Map<String, Object> a = form();
        a.put("sortOrder", 20);
        service.create(a);
        Map<String, Object> b = form();
        b.put("code", "azure");
        b.put("name", "Azure AD");
        b.put("sortOrder", 10);
        service.create(b);
        Map<String, Object> off = form();
        off.put("code", "off");
        off.put("enabled", false);
        service.create(off);

        List<LoginEntry> entries = service.loginEntries();
        assertEquals(java.util.Arrays.asList("oidc:azure", "oidc:kc"),
                entries.stream().map(LoginEntry::getId).collect(Collectors.toList()));
        LoginEntry kc = entries.get(1);
        assertEquals("oidc", kc.getType());
        assertEquals("公司统一登录", kc.getLabel());
        assertEquals("/api/auth/oidc/kc/login", kc.getLoginUrl());
        assertEquals(20, kc.getOrder());
        assertTrue(kc.isBindable());
    }

    @Test
    void 按标识找_只找OIDC类型() {
        LoginProvider saml = new LoginProvider();
        saml.setId(50L);
        saml.setType("saml");
        saml.setCode("kc");
        saml.setName("SAML");
        rows.add(saml);
        assertNull(service.findByCode("kc"));
        service.create(form());
        assertEquals("公司统一登录", service.findByCode("kc").getName());
    }

    @Test
    void 删除() {
        Long id = ((Number) service.create(form()).get("id")).longValue();
        service.delete(id);
        assertTrue(rows.isEmpty());
    }
}
