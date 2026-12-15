package com.opsflow.integration.registry;

import com.opsflow.dao.model.Component;
import com.opsflow.integration.credential.ComponentAuthResolver;
import com.opsflow.integration.credential.ResolvedAuth;
import com.opsflow.integration.registry.FakeRegistryServer.Reply;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 通用 Registry v2：Basic / Bearer 质询、分页、标签排序、镜像存在性、连接检测 */
class RegistryV2ProviderTest {

    private static final String BASIC = RegistryHttpClient.basicAuth("ci", "s3cret");

    private FakeRegistryServer server;
    private RegistryV2Provider provider;
    private ComponentAuthResolver authResolver;
    private Component component;

    @BeforeEach
    void setUp() throws Exception {
        server = new FakeRegistryServer();
        provider = new RegistryV2Provider();
        authResolver = mock(ComponentAuthResolver.class);
        ReflectionTestUtils.setField(provider, "componentAuthResolver", authResolver);
        ReflectionTestUtils.setField(provider, "http", new RegistryHttpClient(2000, 5000));
        component = new Component();
        component.setId(3L);
        component.setType("registry_v2");
        component.setUrl(server.baseUrl() + "/team");
        withCredentials("username_password", "username", "ci", "password", "s3cret");
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    private void withCredentials(String type, String... kv) {
        ResolvedAuth auth = new ResolvedAuth();
        auth.setAuthType(type);
        Map<String, String> config = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            config.put(kv[i], kv[i + 1]);
        }
        auth.setAuthConfig(config);
        when(authResolver.resolve(any())).thenReturn(auth);
    }

    /** registry:2 + htpasswd 的行为：没带或带错 Basic 返回 401 Basic 质询 */
    private Reply basicProtected(Reply ok, FakeRegistryServer.Recorded r) {
        return BASIC.equals(r.authorization) ? ok : new Reply(401, "{}").header("WWW-Authenticate", "Basic realm=\"lab\"");
    }

    /** Docker Hub / ACR 风格：资源要 Bearer，令牌端点用 Basic 换 */
    private void bearerProtected(String method, String path, Reply ok) {
        String challenge = "Bearer realm=\"" + server.baseUrl() + "/token\",service=\"reg\"";
        server.on(method, path, r -> "Bearer tk-1".equals(r.authorization) ? ok
                : new Reply(401, "{}").header("WWW-Authenticate", challenge));
    }

    @Test
    void connectUsesSchemeAndHostForApiAndKeepsPrefixOutOfIt() {
        RegistryConnection conn = provider.connect(component);
        assertEquals(server.baseUrl(), conn.getBaseUrl());
        assertEquals(server.hostPort(), conn.getHost());
        assertEquals("ci", conn.getUsername());
        assertEquals("https://registry-1.docker.io", RegistryV2Provider.apiBase("https://docker.io/myorg", "docker.io"));
        assertEquals("https://reg.local", RegistryV2Provider.apiBase("reg.local/x", "reg.local"));
    }

    @Test
    void basicChallengeIsAnsweredWithCredentials() {
        server.on("GET", "/v2/", r -> basicProtected(new Reply(200, "{}"), r));
        Map<String, Object> ok = provider.testConnection(component);
        assertEquals(true, ok.get("success"), String.valueOf(ok));
        assertEquals("连接成功，认证通过（HTTP 200）", ok.get("message"));

        withCredentials("username_password", "username", "ci", "password", "wrong");
        assertEquals("认证失败，请检查用户名和密码/Token（HTTP 401）", provider.testConnection(component).get("message"));
    }

    @Test
    void bearerChallengeFetchesTokenWithScope() {
        List<String> tokenRequests = new ArrayList<>();
        server.on("GET", "/token?service=reg&scope=repository%3Ateam%2Fapp%3Apull", r -> {
            tokenRequests.add(r.authorization);
            return BASIC.equals(r.authorization) ? new Reply(200, "{\"token\":\"tk-1\"}") : new Reply(401, "{}");
        });
        bearerProtected("GET", "/v2/team/app/tags/list?n=1000",
                new Reply(200, "{\"name\":\"team/app\",\"tags\":[\"v1\",\"main-20261130080000\",\"main-20261201090000\"]}"));

        List<String> tags = provider.listTags(provider.connect(component), "team", "app");
        assertEquals(Arrays.asList("main-20261201090000", "main-20261130080000", "v1"), tags);
        assertEquals(Arrays.asList(BASIC), tokenRequests);
    }

    @Test
    void tagsFollowLinkPagination() {
        server.on("GET", "/v2/team/app/tags/list?n=1000", r -> basicProtected(
                new Reply(200, "{\"tags\":[\"20261201000001\"]}")
                        .header("Link", "</v2/team/app/tags/list?n=1000&last=20261201000001>; rel=\"next\""), r));
        server.on("GET", "/v2/team/app/tags/list?n=1000&last=20261201000001", r -> basicProtected(
                new Reply(200, "{\"tags\":[\"20261201000002\"]}"), r));
        assertEquals(Arrays.asList("20261201000002", "20261201000001"),
                provider.listTags(provider.connect(component), "team", "team/app"));
    }

    @Test
    void imageExistsUsesManifestHeadAndFallsBackToGet() {
        server.on("HEAD", "/v2/team/app/manifests/v1", r -> basicProtected(new Reply(200, ""), r));
        server.on("HEAD", "/v2/team/old/manifests/v1", r -> basicProtected(new Reply(405, ""), r));
        server.on("GET", "/v2/team/old/manifests/v1", r -> basicProtected(new Reply(200, "{}"), r));
        RegistryConnection conn = provider.connect(component);
        assertTrue(provider.imageExists(conn, ImageRef.parse(server.hostPort() + "/team/app:v1")));
        assertTrue(provider.imageExists(conn, ImageRef.parse(server.hostPort() + "/team/old:v1")));
        assertFalse(provider.imageExists(conn, ImageRef.parse(server.hostPort() + "/team/app:v2")));
    }

    @Test
    void anonymousAccessAndHelpfulMessages() {
        when(authResolver.resolve(any())).thenReturn(new ResolvedAuth());
        server.on("GET", "/v2/", new Reply(200, "{}"));
        assertEquals("连接成功（匿名访问）（HTTP 200）", provider.testConnection(component).get("message"));

        server.on("GET", "/v2/", new Reply(401, "{}").header("WWW-Authenticate", "Basic realm=\"x\""));
        assertEquals("仓库要求认证，请关联凭据（HTTP 401）", provider.testConnection(component).get("message"));

        server.on("GET", "/v2/", new Reply(404, "nope"));
        assertTrue(String.valueOf(provider.testConnection(component).get("message")).contains("不是 Docker Registry v2"));

        withCredentials("kubeconfig", "kubeconfig", "x");
        assertEquals("不支持的认证类型: kubeconfig", provider.testConnection(component).get("message"));
    }

    @Test
    void tagOrderPutsTimestampedTagsFirst() {
        List<String> tags = new ArrayList<>(Arrays.asList("latest", "20261130120000", "feature-x-20261201010101", "v2", "v10"));
        tags.sort(RegistryV2Provider.TAG_ORDER);
        assertEquals(Arrays.asList("feature-x-20261201010101", "20261130120000", "v2", "v10", "latest"), tags);
    }

    @Test
    void challengeParsing() {
        Map<String, String> params = RegistryV2Provider.parseChallenge(
                "Bearer realm=\"https://auth.docker.io/token\",service=\"registry.docker.io\",scope=\"repository:a/b:pull\"");
        assertEquals("https://auth.docker.io/token", params.get("realm"));
        assertEquals("registry.docker.io", params.get("service"));
        assertEquals("repository:a/b:pull", params.get("scope"));
    }

    // ---- 翻页：先取完所有页再排序截断；页数有上限；查询失败报错 ----

    /** 第 i 页（从 0 开始）的地址；第一页兼容修复前按 maxTags 拼的 n= */
    private String tagsPage(int i) {
        return i == 0 ? "/v2/team/app/tags/list?n=1000" : "/v2/team/app/tags/list?n=1000&last=p" + i;
    }

    /** 按字典序（= 时间先后）分 pages 页返回时间戳 tag，每页两个；第 i 页是第 2024+i 年的 */
    private void timestampPages(int pages) {
        for (int i = 0; i < pages; i++) {
            int year = 2024 + i;
            Reply reply = new Reply(200, "{\"tags\":[\"" + year + "0101000000\",\"" + year + "0102000000\"]}");
            if (i + 1 < pages) {
                reply.header("Link", "<" + tagsPage(i + 1) + ">; rel=\"next\"");
            }
            server.on("GET", tagsPage(i), reply);
            if (i == 0) {
                server.on("GET", "/v2/team/app/tags/list?n=2", reply);
            }
        }
    }

    private long tagRequests() {
        return server.requests().stream().filter(r -> r.pathAndQuery.startsWith("/v2/team/app/tags/list")).count();
    }

    /** 结果是否标了「列表不完整」；修复前返回普通 List，没有这个标记 */
    private static boolean truncated(List<String> tags) {
        try {
            return (Boolean) tags.getClass().getMethod("isTruncated").invoke(tags);
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    @Test
    void 超过返回上限时取完所有页_返回最新的而不是最旧的() {
        when(authResolver.resolve(any())).thenReturn(new ResolvedAuth());
        ReflectionTestUtils.setField(provider, "maxTags", 2);
        timestampPages(3);
        List<String> tags = provider.listTags(provider.connect(component), "team", "app");
        assertEquals(Arrays.asList("20260102000000", "20260101000000"), tags);
        assertFalse(truncated(tags), "只是按返回上限截掉了旧的，不算列表不完整");
    }

    @Test
    void 页数到上限就停_结果标记为不完整() {
        when(authResolver.resolve(any())).thenReturn(new ResolvedAuth());
        timestampPages(12);
        List<String> tags = provider.listTags(provider.connect(component), "team", "app");
        assertEquals(10, tagRequests(), "默认最多翻 10 页");
        assertEquals(20, tags.size());
        assertTrue(truncated(tags));
    }

    @Test
    void 第一页请求失败时报错_不再当成没有版本() {
        when(authResolver.resolve(any())).thenReturn(new ResolvedAuth());
        server.on("GET", "/v2/team/app/tags/list?n=1000", new Reply(500, "boom"));
        RegistryConnection conn = provider.connect(component);
        RegistryException e = assertThrows(RegistryException.class, () -> provider.listTags(conn, "team", "app"));
        assertTrue(e.getMessage().contains("500"), e.getMessage());
    }

    @Test
    void 对照_仓库不存在时返回空列表() {
        when(authResolver.resolve(any())).thenReturn(new ResolvedAuth());
        assertEquals(new ArrayList<String>(), provider.listTags(provider.connect(component), "team", "nope"));
    }

    @Test
    void 后面的页失败时返回已取到的部分并标记不完整() {
        when(authResolver.resolve(any())).thenReturn(new ResolvedAuth());
        server.on("GET", "/v2/team/app/tags/list?n=1000", new Reply(200, "{\"tags\":[\"20240101000000\"]}")
                .header("Link", "<" + tagsPage(1) + ">; rel=\"next\""));
        server.on("GET", tagsPage(1), new Reply(502, "bad gateway"));
        List<String> tags = provider.listTags(provider.connect(component), "team", "app");
        assertEquals(Arrays.asList("20240101000000"), tags);
        assertTrue(truncated(tags));
    }
}
