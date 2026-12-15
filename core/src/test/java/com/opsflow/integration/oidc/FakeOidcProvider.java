package com.opsflow.integration.oidc;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * 测试用的 OIDC 身份提供方（JDK 自带 HttpServer，只监听 127.0.0.1 随机端口）：
 * 发现文档、JWKS、令牌端点、UserInfo；ID Token 用测试生成的 RSA 密钥签名，可按用例改 claim、换密钥、换签名算法。
 */
final class FakeOidcProvider implements AutoCloseable {

    final HttpServer server;
    final String issuer;
    RSAKey signingKey;
    /** JWKS 端点返回的密钥（换密钥时先只改 signingKey，模拟 IdP 轮换后平台缓存的 JWKS 过期） */
    List<RSAKey> published = new ArrayList<>();
    final AtomicInteger jwksHits = new AtomicInteger();
    final AtomicInteger discoveryHits = new AtomicInteger();
    final List<Map<String, String>> tokenRequests = new ArrayList<>();
    final List<String> tokenAuthHeaders = new ArrayList<>();
    /** 发出去的 ID Token 用的 claim，可在用例里改 */
    final Map<String, Object> idClaims = new LinkedHashMap<>();
    final Map<String, Object> userInfo = new LinkedHashMap<>();
    String idTokenAlg = "RS256";
    String hmacSecret;
    String nonce;
    String discoveryIssuer;
    boolean endSession = true;
    int tokenStatus = 200;
    String tokenError;
    Consumer<JWTClaimsSet.Builder> tweak = b -> { };

    FakeOidcProvider() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        issuer = "http://127.0.0.1:" + server.getAddress().getPort() + "/realms/corp";
        discoveryIssuer = issuer;
        signingKey = new RSAKeyGenerator(2048).keyID("k1").generate();
        published.add(signingKey);
        server.createContext("/realms/corp/.well-known/openid-configuration", this::discovery);
        server.createContext("/realms/corp/certs", this::jwks);
        server.createContext("/realms/corp/token", this::token);
        server.createContext("/realms/corp/userinfo", this::userinfo);
        server.start();
        idClaims.put("sub", "sub-1");
        idClaims.put("preferred_username", "alice");
        idClaims.put("name", "Alice");
        idClaims.put("email", "alice@example.com");
        idClaims.put("email_verified", true);
    }

    void rotateKey() throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("k2").generate();
        published = new ArrayList<>(Collections.singletonList(signingKey));
    }

    private void discovery(HttpExchange ex) throws IOException {
        discoveryHits.incrementAndGet();
        StringBuilder json = new StringBuilder("{");
        json.append("\"issuer\":\"").append(discoveryIssuer).append("\",");
        json.append("\"authorization_endpoint\":\"").append(issuer).append("/auth\",");
        json.append("\"token_endpoint\":\"").append(issuer).append("/token\",");
        json.append("\"jwks_uri\":\"").append(issuer).append("/certs\",");
        json.append("\"userinfo_endpoint\":\"").append(issuer).append("/userinfo\",");
        if (endSession) {
            json.append("\"end_session_endpoint\":\"").append(issuer).append("/logout\",");
        }
        json.append("\"response_types_supported\":[\"code\"],");
        json.append("\"subject_types_supported\":[\"public\"],");
        json.append("\"id_token_signing_alg_values_supported\":[\"RS256\"]}");
        send(ex, 200, json.toString());
    }

    private void jwks(HttpExchange ex) throws IOException {
        jwksHits.incrementAndGet();
        List<com.nimbusds.jose.jwk.JWK> keys = new ArrayList<>();
        for (RSAKey k : published) {
            keys.add(k.toPublicJWK());
        }
        send(ex, 200, new JWKSet(keys).toString());
    }

    private void token(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, String> form = new HashMap<>();
        for (String pair : body.split("&")) {
            int i = pair.indexOf('=');
            if (i > 0) {
                form.put(URLDecoder.decode(pair.substring(0, i), StandardCharsets.UTF_8.name()),
                        URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8.name()));
            }
        }
        tokenRequests.add(form);
        tokenAuthHeaders.add(ex.getRequestHeaders().getFirst("Authorization"));
        if (tokenStatus != 200) {
            send(ex, tokenStatus, "{\"error\":\"" + tokenError + "\",\"error_description\":\"bad code\"}");
            return;
        }
        try {
            send(ex, 200, "{\"access_token\":\"at-1\",\"token_type\":\"Bearer\",\"expires_in\":300,\"id_token\":\""
                    + idToken() + "\"}");
        } catch (Exception e) {
            send(ex, 500, "{}");
        }
    }

    private void userinfo(HttpExchange ex) throws IOException {
        if (!"Bearer at-1".equals(ex.getRequestHeaders().getFirst("Authorization"))) {
            send(ex, 401, "{}");
            return;
        }
        StringBuilder json = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : userInfo.entrySet()) {
            if (!first) {
                json.append(',');
            }
            first = false;
            json.append('"').append(e.getKey()).append("\":\"").append(e.getValue()).append('"');
        }
        json.append('}');
        send(ex, 200, json.toString());
    }

    String idToken() throws Exception {
        JWTClaimsSet.Builder b = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .audience("opsflow")
                .issueTime(new Date())
                .expirationTime(new Date(System.currentTimeMillis() + 300_000));
        if (nonce != null) {
            b.claim("nonce", nonce);
        }
        idClaims.forEach(b::claim);
        tweak.accept(b);
        JWTClaimsSet claims = b.build();
        if ("none".equals(idTokenAlg)) {
            return new PlainJWT(claims).serialize();
        }
        if ("HS256".equals(idTokenAlg)) {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(), claims);
            jwt.sign(new MACSigner(hmacSecret.getBytes(StandardCharsets.UTF_8)));
            return jwt.serialize();
        }
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID())
                .type(JOSEObjectType.JWT).build(), claims);
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    private static void send(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
