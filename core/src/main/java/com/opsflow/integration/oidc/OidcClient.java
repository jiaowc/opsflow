package com.opsflow.integration.oidc;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.proc.BadJOSEException;
import com.nimbusds.jwt.JWT;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.oauth2.sdk.AuthorizationCode;
import com.nimbusds.oauth2.sdk.AuthorizationCodeGrant;
import com.nimbusds.oauth2.sdk.ErrorObject;
import com.nimbusds.oauth2.sdk.ResponseType;
import com.nimbusds.oauth2.sdk.Scope;
import com.nimbusds.oauth2.sdk.TokenRequest;
import com.nimbusds.oauth2.sdk.TokenResponse;
import com.nimbusds.oauth2.sdk.auth.ClientAuthentication;
import com.nimbusds.oauth2.sdk.auth.ClientSecretBasic;
import com.nimbusds.oauth2.sdk.auth.ClientSecretPost;
import com.nimbusds.oauth2.sdk.auth.Secret;
import com.nimbusds.oauth2.sdk.http.HTTPRequest;
import com.nimbusds.oauth2.sdk.http.HTTPResponse;
import com.nimbusds.oauth2.sdk.id.ClientID;
import com.nimbusds.oauth2.sdk.id.Issuer;
import com.nimbusds.oauth2.sdk.id.State;
import com.nimbusds.oauth2.sdk.pkce.CodeChallengeMethod;
import com.nimbusds.oauth2.sdk.pkce.CodeVerifier;
import com.nimbusds.oauth2.sdk.token.AccessToken;
import com.nimbusds.openid.connect.sdk.AuthenticationRequest;
import com.nimbusds.openid.connect.sdk.Nonce;
import com.nimbusds.openid.connect.sdk.OIDCTokenResponse;
import com.nimbusds.openid.connect.sdk.OIDCTokenResponseParser;
import com.nimbusds.openid.connect.sdk.UserInfoRequest;
import com.nimbusds.openid.connect.sdk.UserInfoResponse;
import com.nimbusds.openid.connect.sdk.claims.IDTokenClaimsSet;
import com.nimbusds.openid.connect.sdk.claims.UserInfo;
import com.nimbusds.openid.connect.sdk.op.OIDCProviderMetadata;
import com.nimbusds.openid.connect.sdk.validators.IDTokenValidator;
import com.opsflow.integration.ldap.TrustAllSslSocketFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * OIDC 客户端（基于 Nimbus oauth2-oidc-sdk）：读发现文档、拼授权地址（授权码 + PKCE S256 + state + nonce）、
 * 换令牌、校验 ID Token、按需读 UserInfo、拼 RP 登出地址、测试连接。
 * <ul>
 *   <li>ID Token：校验签名（按 JWKS）、iss、aud、exp / iat（允许时钟偏差）、nonce；只收 RS* / PS* / ES*，
 *       HS* 要在身份源上勾选「允许 HS256」才收（用 Client Secret 校验），不签名的一律拒绝；</li>
 *   <li>发现文档和 JWKS 在内存缓存（{@code opsflow.auth.external.metadata-cache-seconds}）；ID Token 用了缓存里没有的 kid 时
 *       重新拉一次 JWKS（IdP 轮换了密钥）；</li>
 *   <li>出网用 Nimbus 自带的 HTTP 客户端，连接 / 读取超时可配；身份源勾了「跳过证书校验」时不校验证书和主机名。</li>
 * </ul>
 */
@Slf4j
@Component
public class OidcClient {

    private static final List<JWSAlgorithm> ASYMMETRIC = Arrays.asList(
            JWSAlgorithm.RS256, JWSAlgorithm.RS384, JWSAlgorithm.RS512,
            JWSAlgorithm.PS256, JWSAlgorithm.PS384, JWSAlgorithm.PS512,
            JWSAlgorithm.ES256, JWSAlgorithm.ES384, JWSAlgorithm.ES512);
    private static final List<JWSAlgorithm> HMAC = Arrays.asList(JWSAlgorithm.HS256, JWSAlgorithm.HS384, JWSAlgorithm.HS512);

    @Value("${opsflow.auth.external.http-connect-timeout-ms:5000}")
    private int connectTimeoutMs = 5000;

    @Value("${opsflow.auth.external.http-read-timeout-ms:10000}")
    private int readTimeoutMs = 10000;

    @Value("${opsflow.auth.external.clock-skew-seconds:60}")
    private int clockSkewSeconds = 60;

    @Value("${opsflow.auth.external.metadata-cache-seconds:3600}")
    private int metadataCacheSeconds = 3600;

    private final Map<String, Cached<Endpoints>> endpointCache = new ConcurrentHashMap<>();
    private final Map<String, Cached<JWKSet>> jwksCache = new ConcurrentHashMap<>();

    /** 身份源的各个端点 */
    static final class Endpoints {
        final URI authorization;
        final URI token;
        final URI jwks;
        final URI userinfo;
        final URI endSession;
        final List<String> algorithms;

        Endpoints(URI authorization, URI token, URI jwks, URI userinfo, URI endSession, List<String> algorithms) {
            this.authorization = authorization;
            this.token = token;
            this.jwks = jwks;
            this.userinfo = userinfo;
            this.endSession = endSession;
            this.algorithms = algorithms;
        }
    }

    private static final class Cached<T> {
        final T value;
        final long at;

        Cached(T value, long at) {
            this.value = value;
            this.at = at;
        }
    }

    /** 授权地址：浏览器整页跳过去 */
    public URI authorizationUrl(OidcSettings s, String state, String nonce, String codeVerifier) throws OidcException {
        Endpoints e = endpoints(s, false);
        Scope scope = Scope.parse(StringUtils.hasText(s.getScopes()) ? s.getScopes() : "openid");
        if (!scope.contains("openid")) {
            scope.add("openid");
        }
        return new AuthenticationRequest.Builder(new ResponseType("code"), scope, new ClientID(s.getClientId()),
                URI.create(s.getRedirectUri()))
                .endpointURI(e.authorization)
                .state(new State(state))
                .nonce(new Nonce(nonce))
                .codeChallenge(new CodeVerifier(codeVerifier), CodeChallengeMethod.S256)
                .build()
                .toURI();
    }

    /** 用授权码换令牌并校验 ID Token，返回校验通过的身份 */
    public OidcIdentity exchange(OidcSettings s, String code, String codeVerifier, String expectedNonce) throws OidcException {
        Endpoints e = endpoints(s, false);
        ClientID clientId = new ClientID(s.getClientId());
        Secret secret = new Secret(s.getClientSecret() != null ? s.getClientSecret() : "");
        ClientAuthentication auth = OidcSettings.AUTH_POST.equals(s.getClientAuthMethod())
                ? new ClientSecretPost(clientId, secret) : new ClientSecretBasic(clientId, secret);
        TokenRequest tokenRequest = new TokenRequest(e.token, auth,
                new AuthorizationCodeGrant(new AuthorizationCode(code), URI.create(s.getRedirectUri()),
                        new CodeVerifier(codeVerifier)), null);
        OIDCTokenResponse tokens;
        try {
            TokenResponse response = OIDCTokenResponseParser.parse(send(tokenRequest.toHTTPRequest(), s));
            if (!response.indicatesSuccess()) {
                ErrorObject err = response.toErrorResponse().getErrorObject();
                throw new OidcException("换取令牌失败：" + err.getCode()
                        + (err.getDescription() != null ? "（" + err.getDescription() + "）" : ""));
            }
            tokens = (OIDCTokenResponse) response.toSuccessResponse();
        } catch (com.nimbusds.oauth2.sdk.ParseException | ClassCastException ex) {
            throw new OidcException("换取令牌失败：令牌端点的返回不是有效的 OIDC 令牌响应", ex);
        } catch (IOException ex) {
            throw new OidcException("换取令牌失败：" + ex.getMessage(), ex);
        }
        JWT idToken = tokens.getOIDCTokens().getIDToken();
        if (idToken == null) {
            throw new OidcException("令牌端点没有返回 ID Token");
        }
        IDTokenClaimsSet claimsSet = validate(s, e, idToken, expectedNonce);
        Map<String, Object> claims;
        try {
            claims = new LinkedHashMap<>(claimsSet.toJWTClaimsSet().getClaims());
        } catch (com.nimbusds.oauth2.sdk.ParseException ex) {
            throw new OidcException("ID Token 内容无法解析", ex);
        }
        String subject = claimsSet.getSubject().getValue();
        if (s.isUseUserInfo() && e.userinfo != null) {
            mergeUserInfo(s, e, tokens.getOIDCTokens().getAccessToken(), subject, claims);
        }
        return new OidcIdentity(subject, claims, tokens.getOIDCTokens().getIDTokenString());
    }

    /** RP 发起登出的地址；身份源没打开、IdP 没有登出端点或没有 ID Token 时为 null */
    public String endSessionUrl(OidcSettings s, String idToken) {
        if (s == null || !s.isRpLogout() || !StringUtils.hasText(idToken)) {
            return null;
        }
        URI endSession;
        try {
            endSession = endpoints(s, false).endSession;
        } catch (OidcException e) {
            log.warn("取 OIDC 身份源 {} 的登出地址失败: {}", s.getCode(), e.getMessage());
            return null;
        }
        if (endSession == null) {
            return null;
        }
        StringBuilder url = new StringBuilder(endSession.toString());
        url.append(endSession.getRawQuery() == null ? '?' : '&');
        url.append("id_token_hint=").append(enc(idToken));
        if (StringUtils.hasText(s.getPostLogoutRedirectUri())) {
            url.append("&post_logout_redirect_uri=").append(enc(s.getPostLogoutRedirectUri()));
        }
        if (StringUtils.hasText(s.getClientId())) {
            url.append("&client_id=").append(enc(s.getClientId()));
        }
        return url.toString();
    }

    /** 测试连接：读发现文档（不用缓存）和 JWKS，返回给管理员看的说明 */
    public String test(OidcSettings s) throws OidcException {
        if (!StringUtils.hasText(s.getIssuer())) {
            throw new OidcException("请填写 Issuer");
        }
        Endpoints e = endpoints(s, true);
        JWKSet jwks = fetchJwks(s, e);
        jwksCache.put(e.jwks.toString(), new Cached<>(jwks, now()));
        StringBuilder msg = new StringBuilder();
        msg.append(s.isDiscovery() ? "发现文档正常（Issuer 一致）" : "未使用发现文档，按手填的地址");
        msg.append("；JWKS 有 ").append(jwks.getKeys().size()).append(" 个密钥");
        if (!e.algorithms.isEmpty()) {
            msg.append("；ID Token 签名算法：").append(String.join("、", e.algorithms));
        }
        msg.append(e.endSession != null ? "；有登出端点，可以打开「同时退出身份提供方」" : "；没有登出端点，「同时退出身份提供方」不会生效");
        if (s.isUseUserInfo() && e.userinfo == null) {
            msg.append("；没有 UserInfo 端点，「从 UserInfo 补充资料」不会生效");
        }
        return msg.toString();
    }

    // ---------- 内部 ----------

    private IDTokenClaimsSet validate(OidcSettings s, Endpoints e, JWT idToken, String expectedNonce) throws OidcException {
        if (!(idToken instanceof SignedJWT)) {
            throw new OidcException("ID Token 没有签名，已拒绝");
        }
        JWSHeader header = ((SignedJWT) idToken).getHeader();
        JWSAlgorithm alg = header.getAlgorithm();
        Issuer issuer = new Issuer(trimSlash(s.getIssuer()));
        ClientID clientId = new ClientID(s.getClientId());
        Nonce nonce = new Nonce(expectedNonce);
        try {
            if (HMAC.contains(alg)) {
                if (!s.isAllowHs256()) {
                    throw new OidcException("ID Token 用 " + alg + " 签名，身份源没有勾选「允许 HS256」，已拒绝");
                }
                IDTokenValidator validator = new IDTokenValidator(issuer, clientId, alg,
                        new Secret(s.getClientSecret() != null ? s.getClientSecret() : ""));
                validator.setMaxClockSkew(clockSkewSeconds);
                return validator.validate(idToken, nonce);
            }
            if (!ASYMMETRIC.contains(alg)) {
                throw new OidcException("ID Token 的签名算法 " + alg + " 不支持");
            }
            JWKSet jwks = cachedJwks(s, e);
            String kid = header.getKeyID();
            if (kid != null && jwks.getKeyByKeyId(kid) == null) {
                // IdP 轮换了签名密钥：重新拉一次
                jwks = fetchJwks(s, e);
                jwksCache.put(e.jwks.toString(), new Cached<>(jwks, now()));
            }
            IDTokenValidator validator = new IDTokenValidator(issuer, clientId, alg, jwks);
            validator.setMaxClockSkew(clockSkewSeconds);
            return validator.validate(idToken, nonce);
        } catch (BadJOSEException ex) {
            throw new OidcException("ID Token 校验失败：" + ex.getMessage(), ex);
        } catch (JOSEException ex) {
            throw new OidcException("ID Token 签名校验出错：" + ex.getMessage(), ex);
        }
    }

    private void mergeUserInfo(OidcSettings s, Endpoints e, AccessToken accessToken, String subject,
                               Map<String, Object> claims) throws OidcException {
        try {
            HTTPRequest request = new UserInfoRequest(e.userinfo, accessToken).toHTTPRequest();
            UserInfoResponse response = UserInfoResponse.parse(send(request, s));
            if (!response.indicatesSuccess()) {
                ErrorObject err = response.toErrorResponse().getErrorObject();
                throw new OidcException("读取 UserInfo 失败：" + (err != null ? err.getCode() : "未知错误"));
            }
            UserInfo info = response.toSuccessResponse().getUserInfo();
            if (info == null) {
                return;
            }
            if (info.getSubject() == null || !subject.equals(info.getSubject().getValue())) {
                throw new OidcException("UserInfo 返回的用户（sub）和 ID Token 不一致，已拒绝");
            }
            info.toJSONObject().forEach(claims::putIfAbsent);
        } catch (com.nimbusds.oauth2.sdk.ParseException | IOException ex) {
            throw new OidcException("读取 UserInfo 失败：" + ex.getMessage(), ex);
        }
    }

    private Endpoints endpoints(OidcSettings s, boolean fresh) throws OidcException {
        String key = cacheKey(s);
        Cached<Endpoints> cached = endpointCache.get(key);
        if (!fresh && cached != null && now() - cached.at < metadataCacheSeconds * 1000L) {
            return cached.value;
        }
        Endpoints e = s.isDiscovery() ? discover(s) : manual(s);
        endpointCache.put(key, new Cached<>(e, now()));
        return e;
    }

    private Endpoints manual(OidcSettings s) throws OidcException {
        if (!StringUtils.hasText(s.getAuthorizationEndpoint()) || !StringUtils.hasText(s.getTokenEndpoint())
                || !StringUtils.hasText(s.getJwksUri())) {
            throw new OidcException("不使用发现文档时，要填写授权地址、令牌地址和 JWKS 地址");
        }
        return new Endpoints(URI.create(s.getAuthorizationEndpoint()), URI.create(s.getTokenEndpoint()),
                URI.create(s.getJwksUri()), uriOrNull(s.getUserinfoEndpoint()), uriOrNull(s.getEndSessionEndpoint()),
                java.util.Collections.emptyList());
    }

    private Endpoints discover(OidcSettings s) throws OidcException {
        String issuer = trimSlash(s.getIssuer());
        OIDCProviderMetadata metadata;
        try {
            HTTPRequest request = new HTTPRequest(HTTPRequest.Method.GET,
                    URI.create(issuer + "/.well-known/openid-configuration"));
            HTTPResponse response = send(request, s);
            if (response.getStatusCode() != 200) {
                throw new OidcException("读取发现文档失败：HTTP " + response.getStatusCode());
            }
            metadata = OIDCProviderMetadata.parse(response.getBody());
        } catch (com.nimbusds.oauth2.sdk.ParseException ex) {
            throw new OidcException("读取发现文档失败：内容不是有效的 OIDC 发现文档（" + ex.getMessage() + "）", ex);
        } catch (IOException | IllegalArgumentException ex) {
            throw new OidcException("读取发现文档失败：" + ex.getMessage(), ex);
        }
        String declared = metadata.getIssuer() != null ? trimSlash(metadata.getIssuer().getValue()) : null;
        if (!issuer.equals(declared)) {
            throw new OidcException("发现文档里的 Issuer 不一致：配置的是 " + issuer + "，身份提供方声明的是 " + declared);
        }
        if (metadata.getAuthorizationEndpointURI() == null || metadata.getTokenEndpointURI() == null
                || metadata.getJWKSetURI() == null) {
            throw new OidcException("发现文档缺少授权、令牌或 JWKS 地址");
        }
        List<String> algs = metadata.getIDTokenJWSAlgs() == null ? java.util.Collections.emptyList()
                : metadata.getIDTokenJWSAlgs().stream().map(JWSAlgorithm::getName).collect(Collectors.toList());
        return new Endpoints(metadata.getAuthorizationEndpointURI(), metadata.getTokenEndpointURI(),
                metadata.getJWKSetURI(), metadata.getUserInfoEndpointURI(), metadata.getEndSessionEndpointURI(), algs);
    }

    private JWKSet cachedJwks(OidcSettings s, Endpoints e) throws OidcException {
        Cached<JWKSet> cached = jwksCache.get(e.jwks.toString());
        if (cached != null && now() - cached.at < metadataCacheSeconds * 1000L) {
            return cached.value;
        }
        JWKSet jwks = fetchJwks(s, e);
        jwksCache.put(e.jwks.toString(), new Cached<>(jwks, now()));
        return jwks;
    }

    private JWKSet fetchJwks(OidcSettings s, Endpoints e) throws OidcException {
        try {
            HTTPResponse response = send(new HTTPRequest(HTTPRequest.Method.GET, e.jwks), s);
            if (response.getStatusCode() != 200) {
                throw new OidcException("读取 JWKS 失败：HTTP " + response.getStatusCode());
            }
            return JWKSet.parse(response.getBody());
        } catch (IOException | java.text.ParseException ex) {
            throw new OidcException("读取 JWKS 失败：" + ex.getMessage(), ex);
        }
    }

    private HTTPResponse send(HTTPRequest request, OidcSettings s) throws IOException {
        request.setConnectTimeout(connectTimeoutMs);
        request.setReadTimeout(readTimeoutMs);
        if (s.isSkipTlsVerify()) {
            request.setSSLSocketFactory(TrustAllSslSocketFactory.instance());
            request.setHostnameVerifier((host, session) -> true);
        }
        return request.send();
    }

    private static String cacheKey(OidcSettings s) {
        return String.join("|", Objects.toString(trimSlash(s.getIssuer())), String.valueOf(s.isDiscovery()),
                Objects.toString(s.getAuthorizationEndpoint()), Objects.toString(s.getTokenEndpoint()),
                Objects.toString(s.getJwksUri()), Objects.toString(s.getUserinfoEndpoint()),
                Objects.toString(s.getEndSessionEndpoint()), String.valueOf(s.isSkipTlsVerify()));
    }

    private static URI uriOrNull(String v) {
        return StringUtils.hasText(v) ? URI.create(v.trim()) : null;
    }

    private static String trimSlash(String v) {
        if (v == null) {
            return null;
        }
        String t = v.trim();
        while (t.endsWith("/")) {
            t = t.substring(0, t.length() - 1);
        }
        return t;
    }

    private static String enc(String v) {
        try {
            return URLEncoder.encode(v, StandardCharsets.UTF_8.name());
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static long now() {
        return System.currentTimeMillis();
    }

    /** 新的 PKCE code_verifier（Base64URL，43 个字符以上） */
    public static String newCodeVerifier() {
        return new CodeVerifier().getValue();
    }
}
