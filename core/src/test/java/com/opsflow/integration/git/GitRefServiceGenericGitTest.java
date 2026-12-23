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
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 通用 Git 组件（type=git，Gitee、GitCode、Gitea 等）：取分支不调 GitLab / GitHub API，直接 git ls-remote，
 * 凭据用户名取自组件凭据。
 * <p>本地起一个只会回 401 / 404 的 HTTP 服务：git 第一次请求不带凭据，收到 401 后再带 Basic 认证重试，
 * 由此能看到 git 实际发出的用户名和密码。</p>
 */
class GitRefServiceGenericGitTest {

    private HttpServer server;
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final List<String> basicAuth = new CopyOnWriteArrayList<>();
    private GitRefService service;
    private ComponentMapper componentMapper;
    private ComponentAuthResolver resolver;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            paths.add(exchange.getRequestURI().getRawPath());
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            int status;
            if (auth == null) {
                status = 401;
                exchange.getResponseHeaders().add("WWW-Authenticate", "Basic realm=\"test\"");
            } else {
                basicAuth.add(new String(Base64.getDecoder().decode(auth.substring("Basic ".length())),
                        StandardCharsets.UTF_8));
                status = 404;
            }
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();

        componentMapper = mock(ComponentMapper.class);
        resolver = mock(ComponentAuthResolver.class);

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

    private void givenGenericComponent(Long id) {
        Component git = new Component();
        git.setId(id);
        git.setType("git");
        git.setStatus(1);
        git.setUrl(base);
        when(componentMapper.selectById(id)).thenReturn(git);
        ResolvedAuth auth = new ResolvedAuth();
        auth.setAuthType("username_password");
        Map<String, String> config = new HashMap<>();
        config.put("username", "alice");
        config.put("password", "pat-secret");
        auth.setAuthConfig(config);
        when(resolver.resolve(any())).thenReturn(auth);
    }

    @Test
    void 通用Git组件不探测平台API直接用gitLsRemote并带上凭据里的用户名() {
        givenGenericComponent(21L);

        assertThrows(RuntimeException.class, () -> service.listRefs(base + "/team/demo.git", "branch", 21L),
                "测试服务不是真的 Git 服务，ls-remote 最终失败");

        assertFalse(paths.isEmpty(), "git ls-remote 应该请求了仓库地址");
        assertTrue(paths.stream().noneMatch(p -> p.startsWith("/api/")),
                "通用 Git 组件不调 GitLab / GitHub API，实际请求: " + paths);
        assertTrue(paths.stream().allMatch(p -> p.equals("/team/demo.git/info/refs")), "实际请求: " + paths);
        assertEquals("alice:pat-secret", basicAuth.isEmpty() ? null : basicAuth.get(0),
                "凭据用户名取自组件凭据，不再固定为 oauth2");
    }
}
