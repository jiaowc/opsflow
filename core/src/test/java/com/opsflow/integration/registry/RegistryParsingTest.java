package com.opsflow.integration.registry;

import com.opsflow.integration.credential.BasicCredentials;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 仓库地址、镜像全名、Basic 凭据的解析规则 */
class RegistryParsingTest {

    @Test
    void pathPrefixIsWhatFollowsTheHost() {
        assertEquals("myorg", RegistryAddress.extractPathPrefix("https://docker.io/myorg/"));
        assertEquals("a/b", RegistryAddress.extractPathPrefix("registry.local:5000//a/b"));
        assertEquals("", RegistryAddress.extractPathPrefix("https://registry.local:5000"));
        assertEquals("", RegistryAddress.extractPathPrefix(null));
    }

    @Test
    void baseUrlDefaultsToHttpsAndDropsTrailingSlash() {
        assertEquals("https://harbor.local", RegistryAddress.toBaseUrl("harbor.local/"));
        assertEquals("http://127.0.0.1:5000", RegistryAddress.toBaseUrl(" http://127.0.0.1:5000 "));
    }

    @Test
    void imageRefSplitsNamespaceRepositoryAndTag() {
        ImageRef ref = ImageRef.parse("harbor.local:8443/dev/group/ruoyi-vue:20261201120000");
        assertEquals("harbor.local:8443", ref.getRegistry());
        assertEquals("dev", ref.getNamespace());
        assertEquals("group/ruoyi-vue", ref.getRepository());
        assertEquals("20261201120000", ref.getTag());
        assertEquals("dev/group/ruoyi-vue", ref.getPath());
    }

    @Test
    void imageRefDefaultsLikeHarbor() {
        ImageRef ref = ImageRef.parse("harbor.local/nginx");
        assertEquals("library", ref.getNamespace());
        assertEquals("nginx", ref.getRepository());
        assertEquals("latest", ref.getTag());

        ImageRef digest = ImageRef.parse("harbor.local/dev/app@sha256:abc");
        assertEquals("dev", digest.getNamespace());
        assertEquals("app", digest.getRepository());
        assertEquals("sha256:abc", digest.getTag());

        assertNull(ImageRef.parse("nginx:1.27").getRegistry());
    }

    @Test
    void basicCredentialsFollowAuthType() {
        Map<String, String> up = new HashMap<>();
        up.put("username", "robot$ci");
        up.put("password", "p");
        assertEquals("robot$ci", BasicCredentials.from("username_password", up).getUsername());

        Map<String, String> token = new HashMap<>();
        token.put("token", "t");
        BasicCredentials fromToken = BasicCredentials.from("token", token);
        assertEquals("admin", fromToken.getUsername());
        assertEquals("t", fromToken.getPassword());

        Map<String, String> apiKey = new HashMap<>();
        apiKey.put("username", "u");
        apiKey.put("apiKey", "k");
        assertEquals("k", BasicCredentials.from("api_key", apiKey).getPassword());

        assertNull(BasicCredentials.from("kubeconfig", up));
        assertNull(BasicCredentials.from("username_password", new HashMap<>()));
    }
}
