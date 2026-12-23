package com.opsflow.integration.git;

import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.integration.credential.ComponentAuthResolver;
import com.opsflow.integration.credential.ResolvedAuth;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 自建 GitLab（http、非默认端口）拉分支/Tag：协议和端口取自组件配置，项目路径只编码一次。
 */
class GitRefServiceTest {

    private HttpServer server;
    private final List<String> requestedUris = new CopyOnWriteArrayList<>();
    private final List<String> tokens = new CopyOnWriteArrayList<>();
    private GitRefService service;
    private ComponentMapper componentMapper;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            // getRawPath 保留原始编码，才能看出 %2F 有没有被二次编码成 %252F
            requestedUris.add(exchange.getRequestURI().getRawPath());
            String token = exchange.getRequestHeaders().getFirst("PRIVATE-TOKEN");
            tokens.add(token == null ? "" : token);
            String raw = exchange.getRequestURI().getRawPath();
            byte[] body;
            int status = 200;
            if (raw.endsWith("/projects/qa%2Fdemo/repository/branches")) {
                body = "[{\"name\":\"main\"},{\"name\":\"feature/qa-1\"}]".getBytes(StandardCharsets.UTF_8);
            } else if (raw.endsWith("/projects/qa%2Fdemo/repository/tags")) {
                body = "[{\"name\":\"v1.0.0\"}]".getBytes(StandardCharsets.UTF_8);
            } else {
                status = 404;
                body = "{\"message\":\"404 Project Not Found\"}".getBytes(StandardCharsets.UTF_8);
            }
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();

        Component gitlab = new Component();
        gitlab.setId(1L);
        gitlab.setType("gitlab");
        gitlab.setStatus(1);
        gitlab.setUrl(base + "/");

        componentMapper = mock(ComponentMapper.class);
        when(componentMapper.selectById(1L)).thenReturn(gitlab);

        ResolvedAuth auth = new ResolvedAuth();
        auth.setAuthType("token");
        auth.setAuthConfig(Collections.singletonMap("token", "t0ken"));
        ComponentAuthResolver resolver = mock(ComponentAuthResolver.class);
        when(resolver.resolve(any())).thenReturn(auth);

        // 用真实的凭据服务：组件怎么选、凭据发给谁，要和流水线拉代码走同一套规则
        GitCredentialService credentialService = new GitCredentialService();
        ReflectionTestUtils.setField(credentialService, "componentMapper", componentMapper);
        ReflectionTestUtils.setField(credentialService, "componentAuthResolver", resolver);

        service = new GitRefService();
        ReflectionTestUtils.setField(service, "componentAuthResolver", resolver);
        ReflectionTestUtils.setField(service, "gitCredentialService", credentialService);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void http带端口的自建GitLab能拉到分支() {
        List<String> refs = service.listRefs(base + "/qa/demo.git", "branch", 1L);

        assertEquals(Arrays.asList("main", "feature/qa-1"), refs);
        assertEquals(Collections.singletonList("/api/v4/projects/qa%2Fdemo/repository/branches"), requestedUris,
                "项目路径只能编码一次，不能出现 %252F");
        assertEquals(Collections.singletonList("t0ken"), tokens);
    }

    @Test
    void Tag模式返回的是Tag而不是分支() {
        assertEquals(Collections.singletonList("v1.0.0"), service.listRefs(base + "/qa/demo", "tag", 1L));
    }

    @Test
    void 指定的组件与仓库主机不一致时不向仓库主机发送凭据() {
        Component other = gitlabComponent(2L, "http://gitlab.corp.invalid:8929/");
        when(componentMapper.selectById(2L)).thenReturn(other);

        List<String> refs = service.listRefs(base + "/qa/demo.git", "branch", 2L);

        assertEquals(Arrays.asList("main", "feature/qa-1"), refs, "公开仓库不带凭据也能列出分支");
        assertFalse(tokens.isEmpty());
        assertTrue(tokens.stream().allMatch(String::isEmpty), "组件 Token 不能发给组件以外的主机，实际收到: " + tokens);
    }

    @Test
    void 未指定组件时不把地址不一致的最新组件凭据发给仓库主机() {
        Component newest = gitlabComponent(3L, "http://gitlab.corp.invalid:8929/");
        when(componentMapper.selectOne(any())).thenReturn(newest);
        when(componentMapper.selectList(any())).thenReturn(Collections.singletonList(newest));

        service.listRefs(base + "/qa/demo.git", "branch", null);

        assertFalse(tokens.isEmpty());
        assertTrue(tokens.stream().allMatch(String::isEmpty), "组件 Token 不能发给组件以外的主机，实际收到: " + tokens);
    }

    private static Component gitlabComponent(Long id, String url) {
        Component c = new Component();
        c.setId(id);
        c.setType("gitlab");
        c.setStatus(1);
        c.setUrl(url);
        return c;
    }

    @Test
    void 组件地址与仓库地址按主机加端口比较() {
        assertTrue(GitRefService.sameAuthority(URI.create("http://192.168.88.4:18190"), "192.168.88.4:18190"));
        assertTrue(GitRefService.sameAuthority(URI.create("https://git.example.com"), "git.example.com"));
        assertTrue(GitRefService.sameAuthority(URI.create("https://git.example.com:443"), "Git.Example.com"));
        assertTrue(GitRefService.sameAuthority(URI.create("https://git.example.com"), "oauth2@git.example.com"));
        assertFalse(GitRefService.sameAuthority(URI.create("http://192.168.88.4:18190"), "192.168.88.4:8080"));
        assertFalse(GitRefService.sameAuthority(URI.create("http://192.168.88.4:18190"), "192.168.88.4"));
        assertFalse(GitRefService.sameAuthority(URI.create("https://git.example.com"), "other.example.com"));
    }

    @Test
    void GitLab部署在子路径时去掉路径前缀() {
        assertEquals("qa/demo", GitRefService.stripContextPath("/gitlab", "gitlab/qa/demo"));
        assertEquals("qa/demo", GitRefService.stripContextPath("", "qa/demo"));
        assertEquals("gitlabs/demo", GitRefService.stripContextPath("/gitlab", "gitlabs/demo"));
    }

    /** 存疑第 8 条：file:// 和本地路径能列出平台机上别的仓库，使用处也要拒绝（覆盖库里已存的老数据） */
    @Test
    void 不用gitLsRemote读本机仓库() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("opsflow-local-repo");
        try {
            Process p = new ProcessBuilder("git", "init", "-q", dir.toString()).start();
            assertEquals(0, p.waitFor());
            assertThrows(RuntimeException.class, () -> service.listRefs("file://" + dir, "branch", null));
            assertThrows(RuntimeException.class, () -> service.listRefs(dir.toString(), "branch", null));
        } finally {
            org.springframework.util.FileSystemUtils.deleteRecursively(dir);
        }
    }
}
