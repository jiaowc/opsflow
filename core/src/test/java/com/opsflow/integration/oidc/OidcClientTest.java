package com.opsflow.integration.oidc;

import com.nimbusds.oauth2.sdk.pkce.CodeChallenge;
import com.nimbusds.oauth2.sdk.pkce.CodeChallengeMethod;
import com.nimbusds.oauth2.sdk.pkce.CodeVerifier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OIDC 客户端：发现文档、授权地址（授权码 + PKCE S256 + state + nonce）、换令牌、ID Token 校验
 * （签名、iss、aud、exp、nonce，拒绝 alg=none，HS256 默认不收）、JWKS 轮换、UserInfo 补充、RP 登出地址、测试连接。
 */
class OidcClientTest {

    private FakeOidcProvider idp;
    private OidcClient client;
    private OidcSettings settings;

    @BeforeEach
    void setUp() throws Exception {
        idp = new FakeOidcProvider();
        client = new OidcClient();
        ReflectionTestUtils.setField(client, "connectTimeoutMs", 3000);
        ReflectionTestUtils.setField(client, "readTimeoutMs", 3000);
        ReflectionTestUtils.setField(client, "clockSkewSeconds", 60);
        ReflectionTestUtils.setField(client, "metadataCacheSeconds", 3600);
        settings = new OidcSettings();
        settings.setCode("kc");
        settings.setName("公司统一登录");
        settings.setEnabled(true);
        settings.setIssuer(idp.issuer);
        settings.setClientId("opsflow");
        settings.setClientSecret("s3cret");
        settings.setRedirectUri("https://opsflow.example.com/api/auth/oidc/kc/callback");
    }

    @AfterEach
    void tearDown() {
        idp.close();
    }

    private static Map<String, String> query(URI uri) throws Exception {
        Map<String, String> m = new HashMap<>();
        for (String pair : uri.getRawQuery().split("&")) {
            int i = pair.indexOf('=');
            m.put(pair.substring(0, i), URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8.name()));
        }
        return m;
    }

    // ---------- 授权地址 ----------

    @Test
    void 授权地址_授权码加PKCE_S256_带state和nonce() throws Exception {
        String verifier = new CodeVerifier().getValue();
        URI uri = client.authorizationUrl(settings, "st-1", "no-1", verifier);
        assertTrue(uri.toString().startsWith(idp.issuer + "/auth?"), uri.toString());
        Map<String, String> q = query(uri);
        assertEquals("code", q.get("response_type"));
        assertEquals("opsflow", q.get("client_id"));
        assertEquals(settings.getRedirectUri(), q.get("redirect_uri"));
        assertEquals("openid profile email", q.get("scope"));
        assertEquals("st-1", q.get("state"));
        assertEquals("no-1", q.get("nonce"));
        assertEquals("S256", q.get("code_challenge_method"));
        assertEquals(CodeChallenge.compute(CodeChallengeMethod.S256, new CodeVerifier(verifier)).getValue(),
                q.get("code_challenge"));
    }

    @Test
    void 发现文档的issuer和配置的不一致时拒绝() {
        idp.discoveryIssuer = "https://evil.example.com";
        OidcException e = assertThrows(OidcException.class, () -> client.authorizationUrl(settings, "s", "n", "v".repeat(43)));
        assertTrue(e.getMessage().contains("Issuer 不一致"), e.getMessage());
    }

    @Test
    void 发现文档缓存_同一配置只取一次() throws Exception {
        client.authorizationUrl(settings, "s", "n", new CodeVerifier().getValue());
        client.authorizationUrl(settings, "s", "n", new CodeVerifier().getValue());
        assertEquals(1, idp.discoveryHits.get());
    }

    @Test
    void 不用发现文档时用手填的端点() throws Exception {
        settings.setDiscovery(false);
        settings.setAuthorizationEndpoint("https://manual.example.com/authorize");
        settings.setTokenEndpoint(idp.issuer + "/token");
        settings.setJwksUri(idp.issuer + "/certs");
        URI uri = client.authorizationUrl(settings, "s", "n", new CodeVerifier().getValue());
        assertTrue(uri.toString().startsWith("https://manual.example.com/authorize?"), uri.toString());
        assertEquals(0, idp.discoveryHits.get());
    }

    // ---------- 换令牌与 ID Token ----------

    @Test
    void 换令牌_带PKCE_verifier和Basic认证_返回已校验的身份() throws Exception {
        idp.nonce = "no-1";
        String verifier = new CodeVerifier().getValue();
        OidcIdentity identity = client.exchange(settings, "code-1", verifier, "no-1");
        assertEquals("sub-1", identity.getSubject());
        assertEquals("alice", identity.claim("preferred_username"));
        assertEquals("Alice", identity.claim("name"));
        assertEquals("alice@example.com", identity.claim("email"));
        assertTrue(identity.isEmailVerified());
        assertTrue(identity.getIdToken().split("\\.").length == 3);

        Map<String, String> form = idp.tokenRequests.get(0);
        assertEquals("authorization_code", form.get("grant_type"));
        assertEquals("code-1", form.get("code"));
        assertEquals(verifier, form.get("code_verifier"));
        assertEquals(settings.getRedirectUri(), form.get("redirect_uri"));
        String basic = "Basic " + Base64.getEncoder().encodeToString("opsflow:s3cret".getBytes(StandardCharsets.UTF_8));
        assertEquals(basic, idp.tokenAuthHeaders.get(0));
        assertFalse(form.containsKey("client_secret"));
    }

    @Test
    void 换令牌_client_secret_post把密钥放在表单里() throws Exception {
        idp.nonce = "n";
        settings.setClientAuthMethod("client_secret_post");
        client.exchange(settings, "c", new CodeVerifier().getValue(), "n");
        assertEquals("s3cret", idp.tokenRequests.get(0).get("client_secret"));
        assertNull(idp.tokenAuthHeaders.get(0));
    }

    @Test
    void 令牌端点报错时给出原因() {
        idp.tokenStatus = 400;
        idp.tokenError = "invalid_grant";
        OidcException e = assertThrows(OidcException.class,
                () -> client.exchange(settings, "c", new CodeVerifier().getValue(), "n"));
        assertTrue(e.getMessage().contains("invalid_grant"), e.getMessage());
    }

    @Test
    void nonce不符时拒绝() {
        idp.nonce = "other";
        assertThrows(OidcException.class, () -> client.exchange(settings, "c", new CodeVerifier().getValue(), "n"));
    }

    @Test
    void aud不含ClientID时拒绝() {
        idp.nonce = "n";
        idp.tweak = b -> b.audience("someone-else");
        assertThrows(OidcException.class, () -> client.exchange(settings, "c", new CodeVerifier().getValue(), "n"));
    }

    @Test
    void iss不符时拒绝() {
        idp.nonce = "n";
        idp.tweak = b -> b.issuer("https://evil.example.com");
        assertThrows(OidcException.class, () -> client.exchange(settings, "c", new CodeVerifier().getValue(), "n"));
    }

    @Test
    void 过期超过时钟偏差时拒绝_偏差以内可以() throws Exception {
        idp.nonce = "n";
        idp.tweak = b -> b.expirationTime(new Date(System.currentTimeMillis() - 30_000));
        client.exchange(settings, "c", new CodeVerifier().getValue(), "n");
        idp.tweak = b -> b.expirationTime(new Date(System.currentTimeMillis() - 120_000));
        assertThrows(OidcException.class, () -> client.exchange(settings, "c", new CodeVerifier().getValue(), "n"));
    }

    @Test
    void 签名不对时拒绝() throws Exception {
        idp.nonce = "n";
        // 用另一把同 kid 的密钥签名，JWKS 里还是原来的公钥
        idp.signingKey = new com.nimbusds.jose.jwk.gen.RSAKeyGenerator(2048).keyID("k1").generate();
        assertThrows(OidcException.class, () -> client.exchange(settings, "c", new CodeVerifier().getValue(), "n"));
    }

    @Test
    void 不签名的ID_Token一律拒绝() {
        idp.nonce = "n";
        idp.idTokenAlg = "none";
        OidcException e = assertThrows(OidcException.class,
                () -> client.exchange(settings, "c", new CodeVerifier().getValue(), "n"));
        assertTrue(e.getMessage().contains("签名"), e.getMessage());
    }

    @Test
    void HS256默认不收_勾选后用ClientSecret校验() throws Exception {
        idp.nonce = "n";
        idp.idTokenAlg = "HS256";
        idp.hmacSecret = "s3cret-s3cret-s3cret-s3cret-s3cret!";
        settings.setClientSecret(idp.hmacSecret);
        assertThrows(OidcException.class, () -> client.exchange(settings, "c", new CodeVerifier().getValue(), "n"));
        settings.setAllowHs256(true);
        assertEquals("sub-1", client.exchange(settings, "c", new CodeVerifier().getValue(), "n").getSubject());
    }

    @Test
    void IdP轮换签名密钥后_遇到未知kid重新拉一次JWKS() throws Exception {
        idp.nonce = "n";
        client.exchange(settings, "c", new CodeVerifier().getValue(), "n");
        assertEquals(1, idp.jwksHits.get());
        idp.rotateKey();
        assertEquals("sub-1", client.exchange(settings, "c", new CodeVerifier().getValue(), "n").getSubject());
        assertEquals(2, idp.jwksHits.get());
    }

    @Test
    void 打开UserInfo时用它补充资料_sub不一致时拒绝() throws Exception {
        idp.nonce = "n";
        idp.idClaims.remove("email");
        idp.userInfo.put("sub", "sub-1");
        idp.userInfo.put("email", "from-userinfo@example.com");
        settings.setUseUserInfo(true);
        assertEquals("from-userinfo@example.com",
                client.exchange(settings, "c", new CodeVerifier().getValue(), "n").claim("email"));
        idp.userInfo.put("sub", "someone-else");
        assertThrows(OidcException.class, () -> client.exchange(settings, "c", new CodeVerifier().getValue(), "n"));
    }

    // ---------- RP 登出 ----------

    @Test
    void RP登出地址_带id_token_hint和回跳地址() throws Exception {
        settings.setRpLogout(true);
        settings.setPostLogoutRedirectUri("https://opsflow.example.com/index.html");
        String url = client.endSessionUrl(settings, "id.token.value");
        assertTrue(url.startsWith(idp.issuer + "/logout?"), url);
        Map<String, String> q = query(URI.create(url));
        assertEquals("id.token.value", q.get("id_token_hint"));
        assertEquals("https://opsflow.example.com/index.html", q.get("post_logout_redirect_uri"));
    }

    @Test
    void RP登出_没打开或IdP没有登出端点时为null() throws Exception {
        assertNull(client.endSessionUrl(settings, "t"));
        settings.setRpLogout(true);
        idp.endSession = false;
        assertNull(client.endSessionUrl(settings, "t"));
        assertNull(client.endSessionUrl(settings, null));
    }

    // ---------- 测试连接 ----------

    @Test
    void 测试连接_读发现文档和JWKS_说明端点和签名算法() throws Exception {
        String message = client.test(settings);
        assertTrue(message.contains("发现文档") && message.contains("JWKS") && message.contains("RS256"), message);
        assertTrue(message.contains("登出"), message);
    }

    @Test
    void 测试连接_连不上时说明原因() {
        settings.setIssuer("http://127.0.0.1:1/realms/none");
        OidcException e = assertThrows(OidcException.class, () -> client.test(settings));
        assertTrue(e.getMessage().contains("发现文档"), e.getMessage());
    }

    @Test
    void 只改了和端点无关的配置时仍用缓存() throws Exception {
        client.authorizationUrl(settings, "s", "n", new CodeVerifier().getValue());
        settings.setScopes("openid");
        client.authorizationUrl(settings, "s", "n", new CodeVerifier().getValue());
        // scope 不影响端点，仍走缓存；换 Issuer 才重新取
        assertEquals(1, idp.discoveryHits.get());
    }
}
