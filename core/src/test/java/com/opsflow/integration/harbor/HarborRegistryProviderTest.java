package com.opsflow.integration.harbor;

import com.opsflow.dao.model.Component;
import com.opsflow.integration.credential.ComponentAuthResolver;
import com.opsflow.integration.credential.ResolvedAuth;
import com.opsflow.integration.registry.FakeRegistryServer;
import com.opsflow.integration.registry.FakeRegistryServer.Reply;
import com.opsflow.integration.registry.ImageRef;
import com.opsflow.integration.registry.RegistryConnection;
import com.opsflow.integration.registry.RegistryException;
import com.opsflow.integration.registry.RegistryHttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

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

/** Harbor 实现：保持与原 HarborClient / 组件检测一致的接口路径、排序和文案 */
class HarborRegistryProviderTest {

    private FakeRegistryServer server;
    private HarborRegistryProvider provider;
    private ComponentAuthResolver authResolver;
    private Component component;

    @BeforeEach
    void setUp() throws Exception {
        server = new FakeRegistryServer();
        provider = new HarborRegistryProvider();
        authResolver = mock(ComponentAuthResolver.class);
        ReflectionTestUtils.setField(provider, "componentAuthResolver", authResolver);
        ReflectionTestUtils.setField(provider, "http", new RegistryHttpClient(2000, 5000));
        component = new Component();
        component.setId(7L);
        component.setType("harbor");
        component.setUrl(server.baseUrl() + "/harbor/projects");
        when(authResolver.resolve(any())).thenReturn(auth("username_password", "username", "admin", "password", "secret"));
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    private static ResolvedAuth auth(String type, String... kv) {
        ResolvedAuth auth = new ResolvedAuth();
        auth.setAuthType(type);
        Map<String, String> config = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            config.put(kv[i], kv[i + 1]);
        }
        auth.setAuthConfig(config);
        return auth;
    }

    private RegistryConnection connection() {
        // 与旧 HarborClient 一致：API 根地址就是组件地址
        component.setUrl(server.baseUrl());
        return provider.connect(component);
    }

    @Test
    void connectTakesHostOnlyAndBasicCredentials() {
        RegistryConnection conn = provider.connect(component);
        assertEquals(server.hostPort(), conn.getHost());
        assertEquals("admin", conn.getUsername());
        assertEquals("secret", conn.getPassword());
        assertFalse(provider.usesPathPrefix());
        assertFalse(conn.toString().contains("secret"));
    }

    @Test
    void tagsAreSortedByPushTimeNewestFirst() {
        Reply artifacts = new Reply(200, "[{\"push_time\":\"2026-11-30T10:00:00Z\",\"tags\":[{\"name\":\"v1\"}]},"
                + "{\"push_time\":\"2026-12-01T10:00:00Z\",\"tags\":[{\"name\":\"v2\"},{\"name\":\"v1\",\"push_time\":\"2026-11-29T00:00:00Z\"}]}]");
        server.on("GET", "/api/v2.0/projects/dev/repositories/group%2Fapp/artifacts?page_size=100&with_tag=true&sort=-push_time",
                artifacts);
        assertEquals(Arrays.asList("v2", "v1"), provider.listTags(connection(), "dev", "dev/group/app"));
        assertTrue(server.requests().get(0).authorization.startsWith("Basic "));
    }

    @Test
    void imageExistsUsesTheArtifactsEndpoint() {
        server.on("GET", "/api/v2.0/projects/dev/repositories/app/artifacts/v1", new Reply(200, "{}"));
        RegistryConnection conn = connection();
        assertTrue(provider.imageExists(conn, ImageRef.parse(server.hostPort() + "/dev/app:v1")));
        assertFalse(provider.imageExists(conn, ImageRef.parse(server.hostPort() + "/dev/app:v2")));
    }

    @Test
    void namespacesAndRepositoriesStripProjectPrefix() {
        server.on("GET", "/api/v2.0/projects?page_size=100", new Reply(200, "[{\"name\":\"dev\"},{\"name\":\" \"}]"));
        server.on("GET", "/api/v2.0/projects/dev/repositories?page_size=100",
                new Reply(200, "[{\"name\":\"dev/b\"},{\"name\":\"dev/a\"},{\"name\":\"dev/a\"}]"));
        RegistryConnection conn = connection();
        assertEquals(Arrays.asList("dev"), provider.listNamespaces(conn));
        assertEquals(Arrays.asList("a", "b"), provider.listRepositories(conn, "dev"));
    }

    @Test
    void connectionTestMessagesStayTheSame() {
        component.setUrl(server.baseUrl() + "/");
        server.on("GET", "/api/v2.0/projects?page_size=1", new Reply(200, "[]"));
        Map<String, Object> ok = provider.testConnection(component);
        assertEquals(true, ok.get("success"));
        assertEquals("连接成功，Harbor 服务正常（HTTP 200）", ok.get("message"));

        server.on("GET", "/api/v2.0/projects?page_size=1", new Reply(401, "{}"));
        assertEquals("认证失败，请检查用户名和密码/Token（HTTP 401）", provider.testConnection(component).get("message"));

        when(authResolver.resolve(any())).thenReturn(new ResolvedAuth());
        assertEquals("组件认证配置不能为空，请关联凭据或填写认证信息", provider.testConnection(component).get("message"));

        when(authResolver.resolve(any())).thenReturn(auth("oauth", "clientId", "x"));
        assertEquals("不支持的认证类型: oauth", provider.testConnection(component).get("message"));

        when(authResolver.resolve(any())).thenReturn(auth("token", "username", "u"));
        assertEquals("用户名或密码/Token不能为空", provider.testConnection(component).get("message"));
    }

    // ---- 翻页：项目、仓库、制品超过一页时取完；页数有上限；制品按推送时间倒序取；查询失败报错 ----

    /** [{"name":"<prefix>NNN"}, …]，编号 from（含）到 to（不含） */
    private static String names(String prefix, int from, int to) {
        StringBuilder json = new StringBuilder("[");
        for (int i = from; i < to; i++) {
            json.append(i > from ? "," : "").append("{\"name\":\"").append(prefix).append(String.format("%03d", i)).append("\"}");
        }
        return json.append("]").toString();
    }

    /** 第 page 页（从 1 开始）的项目列表地址，与 Harbor 的 Link 头写法一致 */
    private static String projectsPage(int page) {
        return page == 1 ? "/api/v2.0/projects?page_size=100" : "/api/v2.0/projects?page=" + page + "&page_size=100";
    }

    private static boolean truncated(List<String> items) {
        try {
            return (Boolean) items.getClass().getMethod("isTruncated").invoke(items);
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    @Test
    void 项目超过一页时全部列出() {
        server.on("GET", projectsPage(1), new Reply(200, names("p", 0, 100))
                .header("Link", "<" + projectsPage(2) + ">; rel=\"next\""));
        server.on("GET", projectsPage(2), new Reply(200, names("p", 100, 150)));
        List<String> projects = provider.listNamespaces(connection());
        assertEquals(150, projects.size());
        assertEquals("p149", projects.get(149));
        assertFalse(truncated(projects));
    }

    @Test
    void 仓库超过一页时全部列出() {
        String first = "/api/v2.0/projects/dev/repositories?page_size=100";
        String second = "/api/v2.0/projects/dev/repositories?page=2&page_size=100";
        server.on("GET", first, new Reply(200, names("dev/r", 0, 100)).header("Link", "<" + second + ">; rel=\"next\""));
        server.on("GET", second, new Reply(200, names("dev/r", 100, 120)));
        List<String> repos = provider.listRepositories(connection(), "dev");
        assertEquals(120, repos.size());
        assertTrue(repos.contains("r119"));
    }

    @Test
    void 项目列表翻到上限就停_标记为不完整() {
        for (int page = 1; page <= 12; page++) {
            Reply reply = new Reply(200, names("p" + page + "-", 0, 100));
            if (page < 12) {
                reply.header("Link", "<" + projectsPage(page + 1) + ">; rel=\"next\"");
            }
            server.on("GET", projectsPage(page), reply);
        }
        List<String> projects = provider.listNamespaces(connection());
        assertEquals(10, server.requests().size(), "默认最多翻 10 页");
        assertEquals(1000, projects.size());
        assertTrue(truncated(projects));
    }

    @Test
    void 制品按推送时间倒序请求_截断时丢的是旧版本() {
        server.on("GET", "/api/v2.0/projects/dev/repositories/app/artifacts?page_size=100&with_tag=true&sort=-push_time",
                new Reply(200, "[{\"push_time\":\"2026-12-01T10:00:00Z\",\"tags\":[{\"name\":\"v2\"}]}]"));
        assertEquals(Arrays.asList("v2"), provider.listTags(connection(), "dev", "app"));
    }

    @Test
    void 项目名拼进地址前先编码() {
        server.on("GET", "/api/v2.0/projects/a%20b/repositories?page_size=100", new Reply(200, "[{\"name\":\"a b/x\"}]"));
        assertEquals(Arrays.asList("x"), provider.listRepositories(connection(), "a b"));
    }

    @Test
    void 制品第一页请求失败时报错_不再当成没有版本() {
        server.on("GET", "/api/v2.0/projects/dev/repositories/app/artifacts?page_size=100&with_tag=true&sort=-push_time",
                new Reply(500, "boom"));
        RegistryConnection conn = connection();
        RegistryException e = assertThrows(RegistryException.class, () -> provider.listTags(conn, "dev", "app"));
        assertTrue(e.getMessage().contains("500"), e.getMessage());
    }

    @Test
    void 对照_仓库不存在时版本列表为空() {
        assertEquals(Arrays.asList(), provider.listTags(connection(), "dev", "nope"));
    }

    @Test
    void 制品取到返回上限个标签就不再翻页() {
        ReflectionTestUtils.setField(provider, "maxTags", 2);
        String first = "/api/v2.0/projects/dev/repositories/app/artifacts?page_size=100&with_tag=true&sort=-push_time";
        server.on("GET", first, new Reply(200, "[{\"push_time\":\"2026-12-02T10:00:00Z\",\"tags\":[{\"name\":\"v3\"}]},"
                + "{\"push_time\":\"2026-12-01T10:00:00Z\",\"tags\":[{\"name\":\"v2\"}]}]")
                .header("Link", "</api/v2.0/projects/dev/repositories/app/artifacts?page=2&page_size=100>; rel=\"next\""));
        List<String> tags = provider.listTags(connection(), "dev", "app");
        assertEquals(Arrays.asList("v3", "v2"), tags);
        assertEquals(1, server.requests().size());
        assertFalse(truncated(tags));
    }
}
