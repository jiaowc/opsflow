package com.opsflow.integration.registry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.integration.credential.BasicCredentials;
import com.opsflow.integration.credential.ComponentAuthResolver;
import com.opsflow.integration.credential.ResolvedAuth;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 通用 Docker Registry HTTP API v2：阿里云 ACR、腾讯云 TCR、Docker Hub、Nexus、GHCR、自建 registry:2 等。
 * <p>认证按仓库返回的质询走：Basic 直接带账号密码；Bearer 先到 realm 换令牌（带账号密码，或匿名）。
 * 不依赖 /v2/_catalog（Docker Hub、ACR 不开放），所以不支持浏览命名空间和仓库。</p>
 */
@Slf4j
@org.springframework.stereotype.Component
public class RegistryV2Provider implements ImageRegistryProvider {

    public static final String TYPE = "registry_v2";

    /** Docker Hub 的登录名与 API 主机不同 */
    private static final Set<String> DOCKER_HUB_HOSTS = new LinkedHashSet<>(
            Arrays.asList("docker.io", "index.docker.io", "registry-1.docker.io", "registry.hub.docker.com"));
    private static final String DOCKER_HUB_API = "https://registry-1.docker.io";

    private static final String MANIFEST_ACCEPT = String.join(", ",
            "application/vnd.oci.image.index.v1+json",
            "application/vnd.oci.image.manifest.v1+json",
            "application/vnd.docker.distribution.manifest.list.v2+json",
            "application/vnd.docker.distribution.manifest.v2+json",
            "application/vnd.docker.distribution.manifest.v1+prettyjws");

    private static final Pattern CHALLENGE_PARAM = Pattern.compile("(\\w+)=\"([^\"]*)\"");
    /** OpsFlow 生成的 tag 以 yyyyMMddHHmmss 时间戳开头或结尾 */
    private static final Pattern TIMESTAMP = Pattern.compile("(\\d{14})");

    @Autowired
    private ComponentAuthResolver componentAuthResolver;

    @Autowired
    private RegistryHttpClient http;

    @Value("${opsflow.registry.max-tags:1000}")
    private int maxTags = 1000;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public String displayName() {
        return "Docker Registry（通用 v2）";
    }

    @Override
    public RegistryConnection connect(Component component) {
        RegistryConnection connection = new RegistryConnection();
        connection.setComponentId(component.getId());
        connection.setType(TYPE);
        String host = RegistryAddress.extractHost(component.getUrl());
        connection.setHost(host);
        connection.setBaseUrl(apiBase(component.getUrl(), host));
        BasicCredentials credentials = BasicCredentials.from(componentAuthResolver.resolve(component));
        if (credentials != null) {
            connection.setUsername(credentials.getUsername());
            connection.setPassword(credentials.getPassword());
        }
        return connection;
    }

    /** API 根地址：scheme + 主机（路径前缀不参与 /v2 路由）；Docker Hub 换成 registry-1.docker.io */
    static String apiBase(String url, String host) {
        if (host == null) {
            return null;
        }
        if (DOCKER_HUB_HOSTS.contains(host.toLowerCase(Locale.ROOT))) {
            return DOCKER_HUB_API;
        }
        String trimmed = url == null ? "" : url.trim();
        String scheme = trimmed.toLowerCase(Locale.ROOT).startsWith("http://") ? "http://" : "https://";
        return scheme + host;
    }

    @Override
    public Map<String, Object> testConnection(Component component) {
        Map<String, Object> result = new HashMap<>();
        ResolvedAuth auth = componentAuthResolver.resolve(component);
        if (auth.hasAuth() && BasicCredentials.from(auth) == null) {
            return fail(result, BasicCredentials.isSupportedType(auth.getAuthType())
                    ? "用户名或密码/Token不能为空" : "不支持的认证类型: " + auth.getAuthType());
        }
        try {
            RegistryConnection connection = connect(component);
            RegistryHttpClient.Response response = authorized(connection, "GET", connection.getBaseUrl() + "/v2/", null);
            if (response.isSuccess()) {
                result.put("success", true);
                result.put("message", (connection.hasCredentials() ? "连接成功，认证通过" : "连接成功（匿名访问）")
                        + "（HTTP " + response.getStatus() + "）");
            } else if (response.getStatus() == 401) {
                fail(result, connection.hasCredentials()
                        ? "认证失败，请检查用户名和密码/Token（HTTP 401）"
                        : "仓库要求认证，请关联凭据（HTTP 401）");
            } else if (response.getStatus() == 404) {
                fail(result, "地址不是 Docker Registry v2（/v2/ 返回 404），请检查组件地址");
            } else {
                fail(result, "连接失败，HTTP 状态码: " + response.getStatus());
            }
        } catch (Exception e) {
            fail(result, "连接失败: " + e.getMessage());
        }
        return result;
    }

    @Override
    public boolean imageExists(RegistryConnection connection, ImageRef ref) {
        try {
            String url = connection.getBaseUrl() + "/v2/" + ref.getPath() + "/manifests/" + encode(ref.getTag());
            String scope = "repository:" + ref.getPath() + ":pull";
            RegistryHttpClient.Response response = authorized(connection, "HEAD", url, scope);
            if (response.getStatus() == 405) {
                response = authorized(connection, "GET", url, scope);
            }
            return response.isSuccess();
        } catch (Exception e) {
            log.debug("镜像不存在或查询失败: {}", ref, e);
            return false;
        }
    }

    /** tags/list 每页条数（规范允许仓库返回更少，照 Link 头继续翻） */
    static final int TAGS_PAGE_SIZE = 1000;

    /**
     * 仓库按字典序返回 tag，OpsFlow 的时间戳 tag 字典序就是时间先后，第一页是最旧的：
     * 先把所有页取完（受翻页上限保护），再排序，最后截取最新的 maxTags 个。
     * 翻页到上限时缺的正好是最新的那些，结果用 {@link PartialList} 标明没取全。
     */
    @Override
    public List<String> listTags(RegistryConnection connection, String namespace, String repository) {
        String path = joinPath(namespace, repository);
        if (path.isEmpty()) {
            return Collections.emptyList();
        }
        String scope = "repository:" + path + ":pull";
        List<String> fetched = PagedFetcher.fetchAll("镜像标签 " + path,
                connection.getBaseUrl() + "/v2/" + path + "/tags/list?n=" + TAGS_PAGE_SIZE, connection.getBaseUrl(),
                url -> authorized(connection, "GET", url, scope), this::parseTags,
                http.getListMaxPages(), http.getListTimeoutMs(), null);
        List<String> sorted = new ArrayList<>(new LinkedHashSet<>(fetched));
        sorted.sort(TAG_ORDER);
        return PartialList.sameCompleteness(fetched,
                sorted.size() > maxTags ? new ArrayList<>(sorted.subList(0, maxTags)) : sorted);
    }

    private List<String> parseTags(RegistryHttpClient.Response response) throws java.io.IOException {
        List<String> tags = new ArrayList<>();
        JsonNode tagNode = objectMapper.readTree(response.getBody()).path("tags");
        if (tagNode.isArray()) {
            tagNode.forEach(t -> {
                if (t.isTextual() && !t.asText().trim().isEmpty()) {
                    tags.add(t.asText().trim());
                }
            });
        }
        return tags;
    }

    /**
     * v2 tags/list 没有推送时间：带 14 位时间戳的 tag（OpsFlow 生成）按时间戳倒序排前面，其余按名字倒序排后面。
     */
    static final Comparator<String> TAG_ORDER = (a, b) -> {
        String ta = timestamp(a);
        String tb = timestamp(b);
        if (ta != null && tb != null) {
            int byTime = tb.compareTo(ta);
            return byTime != 0 ? byTime : b.compareTo(a);
        }
        if (ta != null) {
            return -1;
        }
        if (tb != null) {
            return 1;
        }
        return b.compareTo(a);
    };

    private static String timestamp(String tag) {
        Matcher matcher = TIMESTAMP.matcher(tag);
        String last = null;
        while (matcher.find()) {
            last = matcher.group(1);
        }
        return last;
    }

    /**
     * 按质询完成认证后发请求：先按已知凭据直接请求（有账号密码时带 Basic），401 时按 WWW-Authenticate 处理一次。
     */
    RegistryHttpClient.Response authorized(RegistryConnection connection, String method, String url, String scope) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", MANIFEST_ACCEPT + ", application/json");
        if (connection.hasCredentials()) {
            headers.put("Authorization", RegistryHttpClient.basicAuth(connection.getUsername(), connection.getPassword()));
        }
        RegistryHttpClient.Response response = send(method, url, headers);
        if (response.getStatus() != 401) {
            return response;
        }
        Optional<String> challenge = response.header("WWW-Authenticate");
        if (!challenge.isPresent()) {
            return response;
        }
        String value = challenge.get().trim();
        if (value.regionMatches(true, 0, "Bearer", 0, 6)) {
            String token = fetchBearerToken(connection, parseChallenge(value), scope);
            if (token == null) {
                return response;
            }
            headers.put("Authorization", "Bearer " + token);
            return send(method, url, headers);
        }
        // Basic 质询：上面已经带过账号密码，仍 401 说明凭据不对
        return response;
    }

    private RegistryHttpClient.Response send(String method, String url, Map<String, String> headers) {
        return "HEAD".equals(method) ? http.head(url, headers) : http.get(url, headers);
    }

    private String fetchBearerToken(RegistryConnection connection, Map<String, String> challenge, String scope) {
        String realm = challenge.get("realm");
        if (realm == null || realm.isEmpty()) {
            return null;
        }
        StringBuilder tokenUrl = new StringBuilder(realm);
        String separator = realm.contains("?") ? "&" : "?";
        if (challenge.get("service") != null) {
            tokenUrl.append(separator).append("service=").append(encode(challenge.get("service")));
            separator = "&";
        }
        String effectiveScope = scope != null ? scope : challenge.get("scope");
        if (effectiveScope != null && !effectiveScope.isEmpty()) {
            tokenUrl.append(separator).append("scope=").append(encode(effectiveScope));
        }
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        if (connection.hasCredentials()) {
            headers.put("Authorization", RegistryHttpClient.basicAuth(connection.getUsername(), connection.getPassword()));
        }
        RegistryHttpClient.Response response = http.get(tokenUrl.toString(), headers);
        if (!response.isSuccess() || response.getBody() == null) {
            log.debug("换取仓库令牌失败: HTTP {}", response.getStatus());
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(response.getBody());
            String token = node.path("token").asText(null);
            if (token == null || token.isEmpty()) {
                token = node.path("access_token").asText(null);
            }
            return token == null || token.isEmpty() ? null : token;
        } catch (Exception e) {
            log.debug("解析仓库令牌失败", e);
            return null;
        }
    }

    static Map<String, String> parseChallenge(String header) {
        Map<String, String> params = new HashMap<>();
        Matcher matcher = CHALLENGE_PARAM.matcher(header);
        while (matcher.find()) {
            params.put(matcher.group(1).toLowerCase(Locale.ROOT), matcher.group(2));
        }
        return params;
    }

    /** Link: </v2/x/tags/list?n=100&last=b>; rel="next"，相对地址补上 API 根地址 */
    static String nextPage(String baseUrl, RegistryHttpClient.Response response) {
        return PagedFetcher.nextPage(baseUrl, response);
    }

    private static String joinPath(String namespace, String repository) {
        String repo = repository == null ? "" : repository.trim();
        String ns = namespace == null ? "" : namespace.trim();
        while (repo.startsWith("/")) {
            repo = repo.substring(1);
        }
        if (ns.isEmpty() || repo.startsWith(ns + "/")) {
            return repo;
        }
        return repo.isEmpty() ? "" : ns + "/" + repo;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static Map<String, Object> fail(Map<String, Object> result, String message) {
        result.put("success", false);
        result.put("message", message);
        return result;
    }
}
