package com.opsflow.integration.git;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import com.opsflow.common.constant.GitComponentTypes;
import com.opsflow.integration.credential.ComponentAuthResolver;
import com.opsflow.integration.credential.ResolvedAuth;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.util.Base64Utils;
import org.springframework.web.client.RestTemplate;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从 Git 仓库获取分支 / Tag 列表
 */
@Slf4j
@org.springframework.stereotype.Component
public class GitRefService {

    private static final Pattern GITHUB_HTTPS = Pattern.compile("https?://github\\.com/([^/]+)/([^/.]+)(?:\\.git)?/?");
    private static final Pattern GITLAB_HTTPS = Pattern.compile("https?://([^/]+)/(.+?)(?:\\.git)?/?$");
    private static final Pattern SSH_GIT = Pattern.compile("git@([^:]+):(.+?)(?:\\.git)?$");
    private static final long CACHE_TTL_MS = 5 * 60 * 1000L;
    private static final int HTTP_CONNECT_TIMEOUT_MS = 3000;
    private static final int HTTP_READ_TIMEOUT_MS = 8000;
    private static final int GIT_LS_REMOTE_TIMEOUT_SEC = 12;

    @Autowired
    private ComponentAuthResolver componentAuthResolver;

    @Autowired
    private GitCredentialService gitCredentialService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RestTemplate restTemplate = createRestTemplate();
    private final ConcurrentHashMap<String, CacheEntry> refCache = new ConcurrentHashMap<>();

    private RestTemplate createRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(HTTP_CONNECT_TIMEOUT_MS);
        factory.setReadTimeout(HTTP_READ_TIMEOUT_MS);
        return new RestTemplate(factory);
    }

    public List<String> listRefs(String gitRepo, String refType) {
        return listRefs(gitRepo, refType, null);
    }

    public List<String> listRefs(String gitRepo, String refType, Long componentId) {
        if (gitRepo == null || gitRepo.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String type = "tag".equalsIgnoreCase(refType) ? "tag" : "branch";
        gitRepo = gitRepo.trim();
        // 库里可能存着旧版本保存的不合规地址，使用时再校验一次
        GitRepoUrlPolicy.assertAllowed(gitRepo);
        String cacheKey = buildCacheKey(gitRepo, type, componentId);

        CacheEntry cached = refCache.get(cacheKey);
        if (cached != null && !cached.isExpired()) {
            return new ArrayList<>(cached.getRefs());
        }

        try {
            List<String> refs = fetchRefs(gitRepo, type, componentId);
            if (!refs.isEmpty()) {
                refCache.put(cacheKey, CacheEntry.of(refs));
            }
            return refs;
        } catch (Exception e) {
            log.error("获取 Git 引用失败: repo={}, type={}", gitRepo, type, e);
            if (cached != null) {
                return new ArrayList<>(cached.getRefs());
            }
            throw new RuntimeException("获取 Git " + ("tag".equals(type) ? "Tag" : "分支") + " 失败: " + e.getMessage(), e);
        }
    }

    private List<String> fetchRefs(String gitRepo, String type, Long componentId) throws Exception {
        // 通用 Git 组件（Gitee、GitCode、Gitea 等）：不探测 GitLab / GitHub API，直接 git ls-remote
        com.opsflow.dao.model.Component component = gitCredentialService.resolveComponentForRepo(gitRepo, componentId);
        if (component != null && GitComponentTypes.isGeneric(component.getType())) {
            return listFromGitRemote(gitRepo, type, componentId);
        }
        if (isGitHubRepo(gitRepo)) {
            List<String> refs = listFromGitHubApi(gitRepo, type, componentId);
            if (!refs.isEmpty()) {
                return refs;
            }
            return listFromGitRemote(gitRepo, type, componentId);
        }
        if (isGitLabRepo(gitRepo)) {
            List<String> refs = listFromGitLabApiQuietly(gitRepo, type, componentId);
            if (!refs.isEmpty()) {
                return refs;
            }
            return listFromGitRemote(gitRepo, type, componentId);
        }
        List<String> refs = listFromGitLabApiQuietly(gitRepo, type, componentId);
        if (!refs.isEmpty()) {
            return refs;
        }
        refs = listFromGitHubApi(gitRepo, type, componentId);
        if (!refs.isEmpty()) {
            return refs;
        }
        return listFromGitRemote(gitRepo, type, componentId);
    }

    private boolean isGitHubRepo(String gitRepo) {
        String lower = gitRepo.toLowerCase();
        return lower.contains("github.com/") || lower.startsWith("git@github.com:");
    }

    private boolean isGitLabRepo(String gitRepo) {
        if (isGitHubRepo(gitRepo)) {
            return false;
        }
        if (gitRepo.startsWith("git@")) {
            return true;
        }
        return gitRepo.startsWith("http://") || gitRepo.startsWith("https://");
    }

    private String buildCacheKey(String gitRepo, String type, Long componentId) {
        return gitRepo + "|" + type + "|" + (componentId == null ? "" : componentId);
    }

    private static class CacheEntry {
        private final List<String> refs;
        private final long expireAt;

        private CacheEntry(List<String> refs, long expireAt) {
            this.refs = refs;
            this.expireAt = expireAt;
        }

        static CacheEntry of(List<String> refs) {
            return new CacheEntry(refs, System.currentTimeMillis() + CACHE_TTL_MS);
        }

        boolean isExpired() {
            return System.currentTimeMillis() > expireAt;
        }

        List<String> getRefs() {
            return refs;
        }
    }

    /** GitLab API 不可用（连接失败、4xx/5xx）时返回空列表，由调用方继续用 git ls-remote 兜底。 */
    private List<String> listFromGitLabApiQuietly(String gitRepo, String type, Long componentId) {
        try {
            return listFromGitLabApi(gitRepo, type, componentId);
        } catch (Exception e) {
            log.warn("GitLab API 获取{}失败，改用 git ls-remote: repo={}, error={}",
                    "tag".equals(type) ? "Tag" : "分支", gitRepo, e.getMessage());
            return Collections.emptyList();
        }
    }

    private List<String> listFromGitLabApi(String gitRepo, String type, Long componentId) {
        GitLabContext ctx = resolveGitLabContext(gitRepo, componentId);
        if (ctx == null) {
            return Collections.emptyList();
        }
        String encodedProject;
        try {
            encodedProject = URLEncoder.encode(ctx.projectPath, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new RuntimeException("URL 编码失败", e);
        }
        String endpoint = "tag".equals(type) ? "tags" : "branches";
        String url = ctx.apiBase + "/api/v4/projects/" + encodedProject + "/repository/" + endpoint + "?per_page=100";

        HttpHeaders headers = buildGitLabHeaders(ctx);
        HttpEntity<String> entity = new HttpEntity<>(headers);
        // 项目路径已编码（/ → %2F），必须用 URI 传入；传 String 会被 RestTemplate 再编码成 %252F
        ResponseEntity<String> response = restTemplate.exchange(URI.create(url), HttpMethod.GET, entity, String.class);
        if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
            return Collections.emptyList();
        }

        Set<String> names = new LinkedHashSet<>();
        try {
            JsonNode root = objectMapper.readTree(response.getBody());
            if (root.isArray()) {
                for (JsonNode node : root) {
                    if (node.has("name")) {
                        names.add(node.get("name").asText());
                    }
                }
            }
        } catch (Exception e) {
            log.debug("解析 GitLab 响应失败", e);
            return Collections.emptyList();
        }
        return new ArrayList<>(names);
    }

    private List<String> listFromGitHubApi(String gitRepo, String type, Long componentId) {
        Matcher matcher = GITHUB_HTTPS.matcher(gitRepo);
        if (!matcher.find()) {
            return Collections.emptyList();
        }
        String owner = matcher.group(1);
        String repo = matcher.group(2);
        String endpoint = "tag".equals(type) ? "tags" : "branches";
        String url = "https://api.github.com/repos/" + owner + "/" + repo + "/" + endpoint + "?per_page=100";

        HttpHeaders headers = buildGitHubHeaders(gitRepo, componentId);
        HttpEntity<String> entity = new HttpEntity<>(headers);
        try {
            ResponseEntity<String> response = restTemplate.exchange(url, HttpMethod.GET, entity, String.class);
            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                return Collections.emptyList();
            }
            Set<String> names = new LinkedHashSet<>();
            JsonNode root = objectMapper.readTree(response.getBody());
            if (root.isArray()) {
                for (JsonNode node : root) {
                    if (node.has("name")) {
                        names.add(node.get("name").asText());
                    }
                }
            }
            return new ArrayList<>(names);
        } catch (Exception e) {
            log.debug("GitHub API 获取失败: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    private List<String> listFromGitRemote(String gitRepo, String type, Long componentId) throws Exception {
        String lsFlag = "tag".equals(type) ? "--tags" : "--heads";
        String credLine = gitCredentialService.buildCredentialStoreLine(gitRepo, componentId);
        Path credFile = null;
        try {
            List<String> cmd = new ArrayList<>();
            cmd.add("git");
            if (credLine != null) {
                // token 只写入 600 权限的临时 store 文件，不出现在进程参数里
                credFile = createCredentialFile(credLine);
                cmd.add("-c");
                cmd.add("credential.helper=");
                cmd.add("-c");
                cmd.add("credential.helper=store --file='" + credFile.toAbsolutePath() + "'");
            }
            // 显式禁用 file 协议，并用 -- 隔开，仓库地址不会被当成参数
            cmd.add("-c");
            cmd.add("protocol.file.allow=never");
            cmd.add("ls-remote");
            cmd.add(lsFlag);
            cmd.add("--");
            cmd.add(gitRepo);
            return runLsRemote(cmd, type);
        } finally {
            if (credFile != null) {
                try {
                    Files.deleteIfExists(credFile);
                } catch (Exception e) {
                    log.warn("删除 Git 临时凭据文件失败: {}", credFile);
                }
            }
        }
    }

    private Path createCredentialFile(String credLine) throws java.io.IOException {
        Path file;
        try {
            file = Files.createTempFile("opsflow-git-cred-", ".tmp",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } catch (UnsupportedOperationException e) {
            // 非 POSIX 文件系统（如 Windows）退化为默认权限
            file = Files.createTempFile("opsflow-git-cred-", ".tmp");
        }
        Files.write(file, (credLine + "\n").getBytes(StandardCharsets.UTF_8));
        return file;
    }

    private List<String> runLsRemote(List<String> cmd, String type) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(cmd);
        // 不继承 JVM 的工作目录：从源码目录运行时它是一个 git 仓库，ls-remote 会读它的配置
        builder.directory(new java.io.File(System.getProperty("java.io.tmpdir")));
        builder.redirectErrorStream(true);
        // 禁止 git 在无凭据时尝试交互式询问用户名密码
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        Process process = builder.start();

        Set<String> names = new LinkedHashSet<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String ref = line.trim();
                if (ref.isEmpty()) {
                    continue;
                }
                int tab = ref.indexOf('\t');
                if (tab <= 0) {
                    continue;
                }
                String refName = ref.substring(tab + 1);
                if ("tag".equals(type) && refName.startsWith("refs/tags/")) {
                    String tag = refName.substring("refs/tags/".length());
                    if (!tag.endsWith("^{}")) {
                        names.add(tag);
                    }
                } else if ("branch".equals(type) && refName.startsWith("refs/heads/")) {
                    names.add(refName.substring("refs/heads/".length()));
                }
            }
        }
        if (!process.waitFor(GIT_LS_REMOTE_TIMEOUT_SEC, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new RuntimeException("git ls-remote 超时");
        }
        int exit = process.exitValue();
        if (exit != 0 && names.isEmpty()) {
            throw new RuntimeException("git ls-remote 执行失败，退出码: " + exit);
        }
        return new ArrayList<>(names);
    }

    private GitLabContext resolveGitLabContext(String gitRepo, Long componentId) {
        // 只有地址与仓库一致的 GitLab 组件才参与：用它的地址调 API，并带上它的凭据
        com.opsflow.dao.model.Component component = gitCredentialService.resolveComponentForRepo(gitRepo, componentId);
        com.opsflow.dao.model.Component gitlab = component != null && "gitlab".equalsIgnoreCase(component.getType())
                ? component : null;
        String apiBase = null;
        String projectPath = null;

        if (gitlab != null && gitlab.getUrl() != null) {
            apiBase = gitlab.getUrl().replaceAll("/+$", "");
            try {
                URI componentUri = URI.create(apiBase);
                Matcher ssh = SSH_GIT.matcher(gitRepo);
                if (ssh.find()) {
                    projectPath = ssh.group(2);
                }
                Matcher https = GITLAB_HTTPS.matcher(gitRepo);
                if (projectPath == null && https.find()) {
                    projectPath = stripContextPath(componentUri.getPath(), https.group(2));
                }
            } catch (Exception e) {
                log.debug("解析 GitLab 地址失败", e);
            }
        }

        if (projectPath == null) {
            // 没有地址一致的组件：按仓库自己的主机调 API，不带任何组件凭据（公开仓库照样能列出）
            gitlab = null;
            Matcher ssh = SSH_GIT.matcher(gitRepo);
            if (ssh.find()) {
                apiBase = "https://" + ssh.group(1);
                projectPath = ssh.group(2);
            } else {
                Matcher https = GITLAB_HTTPS.matcher(gitRepo);
                if (https.find() && !https.group(1).equalsIgnoreCase(GitRepoHosts.GITHUB_HOST)) {
                    // 沿用仓库地址自身的协议，自建 GitLab 常见 http
                    String scheme = gitRepo.regionMatches(true, 0, "http://", 0, 7) ? "http://" : "https://";
                    apiBase = scheme + https.group(1);
                    projectPath = https.group(2);
                }
            }
        }

        if (projectPath == null || apiBase == null) {
            return null;
        }
        GitLabContext ctx = new GitLabContext();
        ctx.apiBase = apiBase;
        ctx.projectPath = projectPath;
        populateGitLabAuth(gitlab, ctx);
        return ctx;
    }

    /** 见 {@link GitRepoHosts#sameAuthority} */
    static boolean sameAuthority(URI componentUri, String repoAuthority) {
        return GitRepoHosts.sameAuthority(componentUri, repoAuthority);
    }

    /** 见 {@link GitRepoHosts#stripContextPath} */
    static String stripContextPath(String contextPath, String repoPath) {
        return GitRepoHosts.stripContextPath(contextPath, repoPath);
    }

    private void populateGitLabAuth(com.opsflow.dao.model.Component gitlab, GitLabContext ctx) {
        if (gitlab == null) {
            return;
        }
        ResolvedAuth auth = componentAuthResolver.resolve(gitlab);
        if (!auth.hasAuth()) {
            return;
        }
        try {
            Map<String, String> config = auth.getAuthConfig();
            String authType = auth.getAuthType();
            if ("token".equals(authType) || "api_key".equals(authType)) {
                String token = config.get("token");
                if (token == null) {
                    token = config.get("apiKey");
                }
                ctx.token = token;
                ctx.authMode = "token";
            } else if ("username_password".equals(authType)) {
                String user = config.get("username");
                String pass = config.get("password");
                if (user != null && pass != null) {
                    String raw = user + ":" + pass;
                    ctx.token = Base64Utils.encodeToString(raw.getBytes(StandardCharsets.UTF_8));
                    ctx.authMode = "basic";
                }
            } else if ("oauth".equals(authType)) {
                String token = config.get("clientSecret");
                if (token == null) {
                    token = config.get("token");
                }
                ctx.token = token;
                ctx.authMode = "token";
            }
        } catch (Exception e) {
            log.debug("读取 GitLab 组件凭据失败", e);
        }
    }

    private HttpHeaders buildGitHubHeaders(String gitRepo, Long componentId) {
        HttpHeaders headers = new HttpHeaders();
        headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
        headers.set("User-Agent", "OpsFlow");
        headers.set("Accept", "application/vnd.github+json");

        // 请求固定发往 api.github.com，所以只用地址就是 github.com 的 GitHub 组件
        com.opsflow.dao.model.Component github = gitCredentialService.resolveComponentForRepo(gitRepo, componentId);
        if (github == null || !"github".equalsIgnoreCase(github.getType())) {
            return headers;
        }
        ResolvedAuth auth = componentAuthResolver.resolve(github);
        if (!auth.hasAuth()) {
            return headers;
        }
        String token = resolveGitToken(auth);
        if (token != null && !token.isEmpty()) {
            headers.set("Authorization", "Bearer " + token);
        }
        return headers;
    }

    private String resolveGitToken(ResolvedAuth auth) {
        Map<String, String> config = auth.getAuthConfig();
        if (config == null) {
            return null;
        }
        String authType = auth.getAuthType();
        if ("token".equals(authType) || "api_key".equals(authType) || "oauth".equals(authType)) {
            String token = config.get("token");
            if (token == null || token.isEmpty()) {
                token = config.get("apiKey");
            }
            if (token == null || token.isEmpty()) {
                token = config.get("clientSecret");
            }
            return token;
        }
        if ("username_password".equals(authType)) {
            String pass = config.get("password");
            if (pass != null && !pass.isEmpty()) {
                return pass;
            }
        }
        return null;
    }

    private HttpHeaders buildGitLabHeaders(GitLabContext ctx) {
        HttpHeaders headers = new HttpHeaders();
        headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
        if (ctx.token != null && !ctx.token.isEmpty()) {
            if ("basic".equals(ctx.authMode)) {
                headers.set("Authorization", "Basic " + ctx.token);
            } else {
                headers.set("PRIVATE-TOKEN", ctx.token);
            }
        }
        return headers;
    }

    private static class GitLabContext {
        private String apiBase;
        private String projectPath;
        private String token;
        private String authMode;
    }
}
