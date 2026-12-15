package com.opsflow.integration.git;

import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.integration.credential.ComponentAuthResolver;
import com.opsflow.integration.credential.ResolvedAuth;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.net.URLDecoder;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GitCredentialServiceTest {

    @Mock
    private ComponentMapper componentMapper;

    @Mock
    private ComponentAuthResolver componentAuthResolver;

    @InjectMocks
    private GitCredentialService service;

    @Test
    void encodesSpecialCharactersInToken() throws Exception {
        String token = "a@b:c/d?e#f%g+h i&j=k";
        String line = GitCredentialService.formatStoreLine("https", "git.example.com", "oauth2", token);

        assertEquals("https://oauth2:a%40b%3Ac%2Fd%3Fe%23f%25g%2Bh%20i%26j%3Dk@git.example.com", line);
        // 编码后 user:token 段只剩一个 ":" 和一个 "@" 作为分隔符
        String userInfo = line.substring("https://".length(), line.lastIndexOf('@'));
        assertEquals(1, userInfo.chars().filter(c -> c == ':').count());
        assertFalse(userInfo.contains("@"));
        assertFalse(userInfo.contains("/"));
        assertEquals(token, URLDecoder.decode(userInfo.substring(userInfo.indexOf(':') + 1).replace("+", "%2B"), "UTF-8"));
    }

    @Test
    void encodesUserAndKeepsPort() {
        assertEquals("http://us%40er:p%3Aw@git.example.com:8080",
            GitCredentialService.formatStoreLine("http", "git.example.com:8080", "us@er", "p:w"));
    }

    @Test
    void buildsGitLabLineFromComponent() {
        Component component = component(7L, "gitlab", "https://git.example.com:8443");
        when(componentMapper.selectById(7L)).thenReturn(component);
        when(componentAuthResolver.resolve(component)).thenReturn(auth("token", "token", "glpat-x@y:z/w"));

        assertEquals("https://oauth2:glpat-x%40y%3Az%2Fw@git.example.com:8443",
            service.buildCredentialStoreLine("https://git.example.com:8443/group/app.git", 7L));
    }

    @Test
    void buildsGitHubLineWithAccessTokenUser() {
        Component component = component(8L, "github", null);
        when(componentMapper.selectById(8L)).thenReturn(component);
        when(componentAuthResolver.resolve(component)).thenReturn(auth("token", "token", "ghp_abc"));

        assertEquals("https://x-access-token:ghp_abc@github.com",
            service.buildCredentialStoreLine("https://github.com/owner/repo.git", 8L));
    }

    @Test
    void returnsNullWithoutUsableCredential() {
        lenient().when(componentMapper.selectOne(any())).thenReturn(null);
        assertNull(service.buildCredentialStoreLine("https://git.example.com/group/app.git", null));
    }

    @Test
    void returnsNullForSshOrUrlWithUserInfo() {
        assertNull(service.buildCredentialStoreLine("git@git.example.com:group/app.git", 1L));
        assertNull(service.buildCredentialStoreLine("https://user@git.example.com/group/app.git", 1L));
        assertNull(service.buildCredentialStoreLine(null, 1L));
        verifyNoInteractions(componentMapper, componentAuthResolver);
    }

    @Test
    void 指定的组件与仓库主机不一致时不生成凭据行() {
        Component component = component(7L, "gitlab", "https://git.example.com");
        when(componentMapper.selectById(7L)).thenReturn(component);
        lenient().when(componentAuthResolver.resolve(component)).thenReturn(auth("token", "token", "glpat-secret"));

        assertNull(service.buildCredentialStoreLine("https://evil.example/group/app.git", 7L));
        assertNull(service.buildCredentialStoreLine("https://git.example.com:8443/group/app.git", 7L), "端口不同也不是同一处");
    }

    @Test
    void 主机名只是包含githubcom时不使用GitHub组件() {
        Component github = component(8L, "github", null);
        lenient().when(componentMapper.selectOne(any())).thenReturn(github);
        lenient().when(componentMapper.selectList(any())).thenReturn(Collections.singletonList(github));
        lenient().when(componentAuthResolver.resolve(github)).thenReturn(auth("token", "token", "ghp_secret"));

        assertNull(service.buildCredentialStoreLine("https://github.com.evil.example/owner/repo.git", null));
    }

    @Test
    void 未指定组件时按地址匹配组件而不是取最新组件() {
        Component newest = component(9L, "gitlab", "https://other.example");
        Component matched = component(3L, "gitlab", "https://git.example.com");
        lenient().when(componentMapper.selectOne(any())).thenReturn(newest);
        lenient().when(componentMapper.selectList(any())).thenReturn(Arrays.asList(newest, matched));
        lenient().when(componentAuthResolver.resolve(newest)).thenReturn(auth("token", "token", "newest-token"));
        lenient().when(componentAuthResolver.resolve(matched)).thenReturn(auth("token", "token", "matched-token"));

        assertEquals("https://oauth2:matched-token@git.example.com",
            service.buildCredentialStoreLine("https://git.example.com/group/app.git", null));
        assertNull(service.buildCredentialStoreLine("https://unknown.example/group/app.git", null),
            "没有地址一致的组件时不附带任何凭据");
    }

    @Test
    void 指定的组件不是Git类型时不生成凭据行() {
        Component harbor = component(10L, "harbor", "https://git.example.com");
        when(componentMapper.selectById(10L)).thenReturn(harbor);
        lenient().when(componentAuthResolver.resolve(harbor)).thenReturn(auth("username_password", "password", "harbor-pass"));

        assertNull(service.buildCredentialStoreLine("https://git.example.com/group/app.git", 10L));
    }

    @Test
    void 通用Git组件用凭据里的用户名和密码() {
        Component component = component(11L, "git", "https://gitee.com");
        when(componentMapper.selectById(11L)).thenReturn(component);
        ResolvedAuth auth = new ResolvedAuth();
        auth.setAuthType("username_password");
        java.util.Map<String, String> config = new java.util.HashMap<>();
        config.put("username", "alice");
        config.put("password", "pat-secret");
        auth.setAuthConfig(config);
        when(componentAuthResolver.resolve(component)).thenReturn(auth);

        assertEquals("https://alice:pat-secret@gitee.com",
            service.buildCredentialStoreLine("https://gitee.com/y_project/RuoYi-Cloud.git", 11L));
    }

    @Test
    void 通用Git组件的Token凭据填了用户名就用它() {
        Component component = component(12L, "git", "http://gitea.local:3000");
        when(componentMapper.selectById(12L)).thenReturn(component);
        ResolvedAuth auth = new ResolvedAuth();
        auth.setAuthType("token");
        java.util.Map<String, String> config = new java.util.HashMap<>();
        config.put("username", "bob");
        config.put("token", "tok");
        auth.setAuthConfig(config);
        when(componentAuthResolver.resolve(component)).thenReturn(auth);

        assertEquals("http://bob:tok@gitea.local:3000",
            service.buildCredentialStoreLine("http://gitea.local:3000/bob/demo.git", 12L));
    }

    @Test
    void 通用Git组件的Token凭据没填用户名时用oauth2() {
        Component component = component(13L, "git", "https://gitcode.com");
        when(componentMapper.selectById(13L)).thenReturn(component);
        when(componentAuthResolver.resolve(component)).thenReturn(auth("token", "token", "tok"));

        assertEquals("https://oauth2:tok@gitcode.com",
            service.buildCredentialStoreLine("https://gitcode.com/org/app.git", 13L));
    }

    @Test
    void GitLab组件的账户密码凭据仍用oauth2作用户名() {
        // 现有行为不变：GitLab 的密码栏填的是 Personal Access Token
        Component component = component(14L, "gitlab", "https://git.example.com");
        when(componentMapper.selectById(14L)).thenReturn(component);
        ResolvedAuth auth = new ResolvedAuth();
        auth.setAuthType("username_password");
        java.util.Map<String, String> config = new java.util.HashMap<>();
        config.put("username", "alice");
        config.put("password", "glpat");
        auth.setAuthConfig(config);
        when(componentAuthResolver.resolve(component)).thenReturn(auth);

        assertEquals("https://oauth2:glpat@git.example.com",
            service.buildCredentialStoreLine("https://git.example.com/group/app.git", 14L));
    }

    private static Component component(Long id, String type, String url) {
        Component c = new Component();
        c.setId(id);
        c.setType(type);
        c.setStatus(1);
        c.setUrl(url);
        return c;
    }

    private static ResolvedAuth auth(String type, String key, String value) {
        ResolvedAuth auth = new ResolvedAuth();
        auth.setAuthType(type);
        auth.setAuthConfig(Collections.singletonMap(key, value));
        return auth;
    }
}
