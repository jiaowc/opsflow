package com.opsflow.web.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.opsflow.common.exception.NotFoundException;
import com.opsflow.api.dto.ComponentDTO;
import com.opsflow.common.constant.ComponentAuthTypes;
import com.opsflow.common.constant.GitComponentTypes;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.util.RequiredFields;
import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.integration.registry.ImageRegistryService;
import com.opsflow.service.ComponentAuthQueryService;
import com.opsflow.service.CredentialService;
import com.opsflow.service.reference.ResourceDeletionGuard;
import com.opsflow.spi.ComponentTypeProvider;
import com.opsflow.spi.ResourceReferenceChecker;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.integration.sonar.SonarQubeAuth;
import com.opsflow.integration.sonar.SonarQubeConnectionTester;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import com.opsflow.web.security.RequiresPermission;

/**
 * 组件管理控制器
 */
@RequiresPermission("credential:manage")
@RestController
@RequestMapping("/api/component")
public class ComponentController {

    @Autowired
    private ComponentMapper componentMapper;

    @Autowired
    private ResourceDeletionGuard deletionGuard;

    @Autowired
    private CredentialService credentialService;

    @Autowired
    private ComponentAuthQueryService componentAuthQueryService;

    @Autowired
    private ImageRegistryService imageRegistryService;

    @Autowired
    private SonarQubeConnectionTester sonarQubeConnectionTester;

    /** 扩展提供的组件类型（type → 实现）；社区版为空 */
    private final Map<String, ComponentTypeProvider> typeProviders = new LinkedHashMap<>();

    @Autowired(required = false)
    public void setTypeProviders(List<ComponentTypeProvider> providers) {
        typeProviders.clear();
        if (providers != null) {
            for (ComponentTypeProvider provider : providers) {
                typeProviders.put(provider.type().trim().toLowerCase(), provider);
            }
        }
    }
    
    private ObjectMapper objectMapper = new ObjectMapper();

    private static final int CONNECT_TIMEOUT_MS = 3000;
    private static final int READ_TIMEOUT_MS = 5000;
    /** 通用 Git 检测访问的是站点首页，GitCode 等首字节常要 3～5 秒，读超时放宽 */
    private static final int GENERIC_GIT_READ_TIMEOUT_MS = 15000;
    private static final long TEST_CACHE_TTL_MS = 2 * 60 * 1000L;

    /** 实际使用的读超时，默认取上面两个常量；测试里按比例调短，不用真等 5 秒以上 */
    private int readTimeoutMs = READ_TIMEOUT_MS;
    private int genericGitReadTimeoutMs = GENERIC_GIT_READ_TIMEOUT_MS;

    /** 组件认证配置中的密钥类字段：响应中打码，请求中为空或掩码时保留原值 */
    private static final java.util.Set<String> SECRET_AUTH_KEYS = new java.util.HashSet<>(java.util.Arrays.asList(
            "password", "token", "apiKey", "clientSecret", "privateKey", "passphrase", "configContent", "kubeconfig"));

    private static final String SECRET_MASK = "******";

    private static final String AUTH_REQUIRED_MESSAGE = "组件认证配置不能为空，请关联凭据或填写认证信息";
    /** 认证方式为「无需认证」时可以匿名检测的内置类型 */
    private static final Set<String> ANONYMOUS_GIT_TYPES = new HashSet<>(Arrays.asList("github", "gitlab"));

    private final ConcurrentHashMap<Long, CachedTestResult> testResultCache = new ConcurrentHashMap<>();

    private static class CachedTestResult {
        final Map<String, Object> result;
        final long expiresAt;

        CachedTestResult(Map<String, Object> result, long expiresAt) {
            this.result = result;
            this.expiresAt = expiresAt;
        }

        boolean isValid() {
            return System.currentTimeMillis() < expiresAt;
        }
    }

    /**
     * 创建组件
     */
    @PostMapping("/create")
    public ComponentDTO createComponent(@RequestBody ComponentDTO request) {
        try {
            // 参数验证
            if (request.getName() == null || request.getName().trim().isEmpty()) {
                throw new IllegalArgumentException("组件名称不能为空");
            }
            if (request.getType() == null || request.getType().trim().isEmpty()) {
                throw new IllegalArgumentException("组件类型不能为空");
            }
            if (request.getUrl() == null || request.getUrl().trim().isEmpty()) {
                throw new IllegalArgumentException("访问地址不能为空");
            }
            validateComponentAuth(request);
            
            Component component = new Component();
            BeanUtils.copyProperties(request, component, "authConfig", "authType", "credentialId");
            component.setName(request.getName().trim());
            component.setType(request.getType().trim());
            component.setUrl(request.getUrl().trim());
            applyAuthFromRequest(component, request);
            validateManualAuthConfig(component);
            
            component.setStatus(1);
            component.setCreateTime(LocalDateTime.now());
            component.setUpdateTime(LocalDateTime.now());
            
            componentMapper.insert(component);
            
            return getComponentDTO(component);
        } catch (IllegalArgumentException | BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("创建组件失败: " + e.getMessage(), e);
        }
    }

    /**
     * 查询组件列表
     */
    @GetMapping("/list")
    public List<ComponentDTO> listComponents(@RequestParam(required = false) String type) {
        QueryWrapper<Component> wrapper = new QueryWrapper<>();
        if (type != null && !type.isEmpty()) {
            wrapper.eq("type", type);
        }
        wrapper.orderByDesc("create_time");
        
        List<Component> components = componentMapper.selectList(wrapper);
        return components.stream().map(this::getComponentDTO).collect(Collectors.toList());
    }

    /**
     * 下拉选项：仅返回 id / 名称 / 类型 / 地址 / 状态，不含认证配置（服务表单选择 Git 组件用）
     */
    @RequiresPermission({"credential:manage", "service:view", "service:manage", "pipeline_config:manage"})
    @GetMapping("/options")
    public List<Map<String, Object>> options(@RequestParam(required = false) String type) {
        QueryWrapper<Component> wrapper = new QueryWrapper<>();
        if (type != null && !type.isEmpty()) {
            wrapper.eq("type", type);
        }
        wrapper.orderByDesc("create_time");
        return componentMapper.selectList(wrapper).stream().map(c -> {
            Map<String, Object> item = new java.util.LinkedHashMap<>();
            item.put("id", c.getId());
            item.put("name", c.getName());
            item.put("type", c.getType());
            item.put("url", c.getUrl());
            item.put("status", c.getStatus());
            return item;
        }).collect(Collectors.toList());
    }

    /**
     * 查询组件详情
     */
    @GetMapping("/{id}")
    public ComponentDTO getComponent(@PathVariable Long id) {
        Component component = componentMapper.selectById(id);
        if (component == null) {
            throw new NotFoundException("组件不存在");
        }
        return getComponentDTO(component);
    }

    /**
     * 更新组件
     */
    @PutMapping("/{id}")
    public ComponentDTO updateComponent(@PathVariable Long id, @RequestBody ComponentDTO request) {
        Component component = componentMapper.selectById(id);
        if (component == null) {
            throw new NotFoundException("组件不存在");
        }

        validateComponentAuth(request);
        // 名称、类型、地址没带表示不改，带了空值拒绝
        String name = RequiredFields.optionalText(request.getName(), "组件名称");
        String type = RequiredFields.optionalText(request.getType(), "组件类型");
        String url = RequiredFields.optionalText(request.getUrl(), "访问地址");
        BeanUtils.copyProperties(request, component, "id", "createTime", "authConfig", "authType", "credentialId",
                "name", "type", "url");
        if (name != null) {
            component.setName(name);
        }
        if (type != null) {
            component.setType(type);
        }
        if (url != null) {
            component.setUrl(url);
        }
        
        try {
            applyAuthFromRequest(component, request);
        } catch (IllegalArgumentException | BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("认证配置格式错误", e);
        }
        validateManualAuthConfig(component);
        
        component.setUpdateTime(LocalDateTime.now());
        componentMapper.update(component, authClearingUpdate(component));
        invalidateComponentTestCache(id);
        
        return getComponentDTO(component);
    }

    /**
     * 按 id 更新组件，并把被清空的认证列显式写成 NULL。
     * <p>updateById 默认跳过值为 null 的字段：改成无需认证、钥匙串和手填互相切换时，
     * 实体上的 authConfig / credentialId 虽然置了 null，库里的旧值却会原样保留。
     * 这里只对值为 null 的这两列追加 SET NULL；有值时仍走实体字段写入（authConfig 经加密 typeHandler）。</p>
     */
    private LambdaUpdateWrapper<Component> authClearingUpdate(Component component) {
        LambdaUpdateWrapper<Component> wrapper = new LambdaUpdateWrapper<Component>()
                .eq(Component::getId, component.getId());
        if (component.getAuthConfig() == null) {
            wrapper.set(Component::getAuthConfig, null);
        }
        if (component.getCredentialId() == null) {
            wrapper.set(Component::getCredentialId, null);
        }
        return wrapper;
    }

    /**
     * 删除组件
     */
    @DeleteMapping("/{id}")
    public boolean deleteComponent(@PathVariable Long id) {
        // 服务还关联着该组件时不能删：删掉后拉代码会悄悄不带凭据，私有库只报看不懂的认证错误
        deletionGuard.assertDeletable(ResourceReferenceChecker.COMPONENT, id);
        boolean deleted = componentMapper.deleteById(id) > 0;
        if (deleted) {
            invalidateComponentTestCache(id);
        }
        return deleted;
    }

    /**
     * 批量测试组件连接（服务端并行检测，带短期缓存）
     */
    @PostMapping("/test/batch")
    public Map<String, Object> testComponentsBatch(@RequestBody List<Long> ids) {
        Map<String, Object> results = new ConcurrentHashMap<>();
        if (ids == null || ids.isEmpty()) {
            return results;
        }
        ids.parallelStream().forEach(id -> results.put(String.valueOf(id), runComponentTest(id, false)));
        return results;
    }

    /**
     * 测试组件连接
     */
    @PostMapping("/{id}/test")
    public Map<String, Object> testComponent(@PathVariable Long id,
            @RequestParam(defaultValue = "false") boolean force) {
        return runComponentTest(id, force);
    }

    private Map<String, Object> runComponentTest(Long id, boolean forceRefresh) {
        if (!forceRefresh) {
            CachedTestResult cached = testResultCache.get(id);
            if (cached != null) {
                if (cached.isValid()) {
                    return new HashMap<>(cached.result);
                }
                testResultCache.remove(id);
            }
        }

        Map<String, Object> result = executeComponentTest(id);
        testResultCache.put(id, new CachedTestResult(new HashMap<>(result), System.currentTimeMillis() + TEST_CACHE_TTL_MS));
        return result;
    }

    private void invalidateComponentTestCache(Long id) {
        if (id != null) {
            testResultCache.remove(id);
        }
    }

    private Map<String, Object> executeComponentTest(Long id) {
        Map<String, Object> result = new HashMap<>();

        try {
            Component component = componentMapper.selectById(id);
            if (component == null) {
                result.put("success", false);
                result.put("message", "组件不存在");
                return result;
            }

            if (component.getUrl() == null || component.getUrl().trim().isEmpty()) {
                result.put("success", false);
                result.put("message", "组件URL不能为空");
                return result;
            }

            // 镜像仓库类组件（Harbor、通用 Registry v2）由各自实现检测，通用 v2 允许不配凭据（匿名访问）
            if (imageRegistryService.isRegistryType(component.getType())) {
                return imageRegistryService.testConnection(component);
            }

            // 通用 Git（Gitee、GitCode、Gitea 等）没有统一的 API：只检测地址可达，不要求凭据、也不发凭据
            if (GitComponentTypes.isGeneric(component.getType())) {
                return testGenericGitReachable(component.getUrl().trim());
            }

            // SonarQube：允许「无需认证」（只检测服务可用），配了 Token 再校验 Token
            if (component.getType() != null && SonarQubeAuth.COMPONENT_TYPE.equalsIgnoreCase(component.getType().trim())) {
                String token = componentAuthQueryService.hasAuth(component)
                    ? SonarQubeAuth.resolveToken(componentAuthQueryService.resolveAuthType(component),
                        componentAuthQueryService.resolveAuthConfig(component))
                    : null;
                return sonarQubeConnectionTester.test(component.getUrl().trim(), token);
            }

            // 扩展提供的组件类型（如企业版配置中心）由各自实现检测
            ComponentTypeProvider typeProvider = component.getType() == null ? null
                    : typeProviders.get(component.getType().trim().toLowerCase());
            if (typeProvider != null) {
                if (typeProvider.requiresAuth() && !componentAuthQueryService.hasAuth(component)) {
                    result.put("success", false);
                    result.put("message", AUTH_REQUIRED_MESSAGE);
                    return result;
                }
                return typeProvider.testConnection(component);
            }

            if (!componentAuthQueryService.hasAuth(component)) {
                // GitHub / GitLab 选了「无需认证」：按匿名访问检测，和取分支一致（只能读公开仓库）
                String anonymousType = component.getType() != null ? component.getType().trim().toLowerCase() : "";
                if (ANONYMOUS_GIT_TYPES.contains(anonymousType)
                        && ComponentAuthTypes.isNone(componentAuthQueryService.resolveAuthType(component))) {
                    return testGitAnonymously(anonymousType, component.getUrl());
                }
                result.put("success", false);
                result.put("message", AUTH_REQUIRED_MESSAGE);
                return result;
            }

            Map<String, String> authConfig = componentAuthQueryService.resolveAuthConfig(component);
            String authType = componentAuthQueryService.resolveAuthType(component);

            String componentType = component.getType() != null ? component.getType().toLowerCase() : "";

            switch (componentType) {
                case "nexus":
                    result = testNexusConnection(component.getUrl(), authType, authConfig);
                    break;
                case "gitlab":
                    result = testGitLabConnection(component.getUrl(), authType, authConfig);
                    break;
                case "github":
                    result = testGitHubConnection(component.getUrl(), authType, authConfig);
                    break;
                case "k8s":
                case "kubernetes":
                    result = testK8sConnection(component.getUrl(), authType, authConfig);
                    break;
                default:
                    result.put("success", false);
                    result.put("message", "暂不支持该组件类型的连接测试: " + componentType);
            }

        } catch (Exception e) {
            result.put("success", false);
            result.put("message", "测试连接时发生错误: " + e.getMessage());
        }

        return result;
    }

    private void applyConnectionTimeouts(HttpURLConnection connection) {
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(readTimeoutMs);
    }
    
    /**
     * 测试 Nexus 连接（兼容 Nexus 3 / Nexus 2）
     */
    private Map<String, Object> testNexusConnection(String url, String authType, Map<String, String> authConfig) {
        Map<String, Object> result = new HashMap<>();

        try {
            String username;
            String password;

            if ("username_password".equals(authType)) {
                username = authConfig.get("username");
                password = authConfig.get("password");
            } else if ("token".equals(authType)) {
                username = authConfig.getOrDefault("username", "admin");
                password = authConfig.get("token");
            } else if ("api_key".equals(authType)) {
                username = authConfig.getOrDefault("username", "admin");
                password = authConfig.get("apiKey");
            } else {
                result.put("success", false);
                result.put("message", "不支持的认证类型: " + authType);
                return result;
            }

            if (username == null || password == null || username.isEmpty() || password.isEmpty()) {
                result.put("success", false);
                result.put("message", "用户名或密码/Token不能为空");
                return result;
            }

            String baseUrl = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
            String[] apiPaths = {
                "/service/rest/v1/repositories?pageSize=1",
                "/service/local/repo_groups"
            };

            int lastStatus = -1;
            for (String apiPath : apiPaths) {
                HttpURLConnection connection = (HttpURLConnection) new URI(baseUrl + apiPath).toURL().openConnection();
                applyConnectionTimeouts(connection);
                connection.setRequestMethod("GET");
                connection.setRequestProperty("Accept", "application/json");

                String credentials = username + ":" + password;
                String encoded = Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
                connection.setRequestProperty("Authorization", "Basic " + encoded);

                int statusCode = connection.getResponseCode();
                connection.disconnect();
                lastStatus = statusCode;

                if (statusCode >= 200 && statusCode < 300) {
                    result.put("success", true);
                    result.put("message", "连接成功，Nexus 服务正常（HTTP " + statusCode + "）");
                    return result;
                }
                if (statusCode == 401) {
                    result.put("success", false);
                    result.put("message", "认证失败，请检查用户名和密码/Token（HTTP 401）");
                    return result;
                }
            }

            result.put("success", false);
            result.put("message", "连接失败，HTTP 状态码: " + lastStatus);
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", "连接失败: " + e.getMessage());
        }

        return result;
    }

    /**
     * 测试 GitLab 连接
     */
    private Map<String, Object> testGitLabConnection(String url, String authType, Map<String, String> authConfig) {
        Map<String, Object> result = new HashMap<>();

        try {
            String baseUrl = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
            String apiUrl = baseUrl + "/api/v4/user";

            HttpURLConnection connection = (HttpURLConnection) new URI(apiUrl).toURL().openConnection();
            applyConnectionTimeouts(connection);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Accept", "application/json");

            if ("username_password".equals(authType)) {
                String username = authConfig.get("username");
                String password = authConfig.get("password");
                if (username == null || password == null || username.isEmpty() || password.isEmpty()) {
                    result.put("success", false);
                    result.put("message", "用户名或密码/Token不能为空");
                    return result;
                }
                // GitLab 常用 Personal Access Token 作为密码
                if (password.startsWith("glpat-") || password.length() >= 20) {
                    connection.setRequestProperty("PRIVATE-TOKEN", password);
                } else {
                    String credentials = username + ":" + password;
                    String encoded = Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
                    connection.setRequestProperty("Authorization", "Basic " + encoded);
                }
            } else if ("token".equals(authType)) {
                String token = authConfig.get("token");
                if (token == null || token.isEmpty()) {
                    result.put("success", false);
                    result.put("message", "Token 不能为空");
                    return result;
                }
                connection.setRequestProperty("PRIVATE-TOKEN", token);
            } else if ("api_key".equals(authType)) {
                String apiKey = authConfig.get("apiKey");
                if (apiKey == null || apiKey.isEmpty()) {
                    result.put("success", false);
                    result.put("message", "API 密钥不能为空");
                    return result;
                }
                connection.setRequestProperty("PRIVATE-TOKEN", apiKey);
            } else if ("oauth".equals(authType)) {
                String token = authConfig.get("clientSecret");
                if (token == null || token.isEmpty()) {
                    token = authConfig.get("token");
                }
                if (token == null || token.isEmpty()) {
                    result.put("success", false);
                    result.put("message", "OAuth Token 不能为空");
                    return result;
                }
                connection.setRequestProperty("Authorization", "Bearer " + token);
            } else {
                result.put("success", false);
                result.put("message", "不支持的认证类型: " + authType);
                return result;
            }

            int statusCode = connection.getResponseCode();
            if (statusCode >= 200 && statusCode < 300) {
                result.put("success", true);
                result.put("message", "连接成功，GitLab 服务正常（HTTP " + statusCode + "）");
            } else if (statusCode == 401) {
                result.put("success", false);
                result.put("message", "认证失败，请检查 Token 或账户密码（HTTP 401）");
            } else if (statusCode == 404) {
                result.put("success", false);
                result.put("message", "GitLab API 不可用，请确认访问地址是否正确（HTTP 404）");
            } else {
                result.put("success", false);
                result.put("message", "连接失败，HTTP 状态码: " + statusCode);
            }
            connection.disconnect();
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", "连接失败: " + e.getMessage());
        }

        return result;
    }

    /**
     * 测试 GitHub 连接
     */
    private Map<String, Object> testGitHubConnection(String url, String authType, Map<String, String> authConfig) {
        Map<String, Object> result = new HashMap<>();

        try {
            String baseUrl = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
            String apiUrl = resolveGitHubApiUserUrl(baseUrl);

            if ("username_password".equals(authType)) {
                return testGitHubWithPasswordStrategies(apiUrl, authConfig);
            }

            String authorization = buildGitHubAuthorization(authType, authConfig, result);
            if (authorization == null) {
                return result;
            }

            int statusCode = executeGitHubApiRequest(apiUrl, authorization);
            return buildGitHubTestResult(statusCode);
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", "连接失败: " + e.getMessage());
            return result;
        }
    }

    private Map<String, Object> testGitHubWithPasswordStrategies(String apiUrl, Map<String, String> authConfig) {
        Map<String, Object> result = new HashMap<>();
        String username = authConfig.get("username");
        String password = authConfig.get("password");
        if (username == null || password == null || username.isEmpty() || password.isEmpty()) {
            result.put("success", false);
            result.put("message", "用户名或密码/Token不能为空");
            return result;
        }

        String[] authHeaders = new String[] {
            "Bearer " + password,
            "token " + password,
            "Basic " + Base64.getEncoder().encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8))
        };

        int lastStatus = 401;
        try {
            for (String authorization : authHeaders) {
                lastStatus = executeGitHubApiRequest(apiUrl, authorization);
                if (lastStatus >= 200 && lastStatus < 300) {
                    return buildGitHubTestResult(lastStatus);
                }
                if (lastStatus != 401) {
                    return buildGitHubTestResult(lastStatus);
                }
            }
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", "连接失败: " + e.getMessage());
            return result;
        }

        result.put("success", false);
        result.put("message", "认证失败（HTTP 401）。GitHub API 不支持网页登录密码，请使用 Personal Access Token (PAT)："
                + "在凭据中选择「Token」类型存放 PAT，或在「账户密码」的密码栏填写 PAT（非 GitHub 登录密码）。"
                + "创建路径：GitHub → Settings → Developer settings → Personal access tokens");
        return result;
    }

    private String buildGitHubAuthorization(String authType, Map<String, String> authConfig, Map<String, Object> result) {
        if ("token".equals(authType)) {
            String token = authConfig.get("token");
            if (token == null || token.isEmpty()) {
                result.put("success", false);
                result.put("message", "Token 不能为空");
                return null;
            }
            return "Bearer " + token;
        }
        if ("api_key".equals(authType)) {
            String apiKey = authConfig.get("apiKey");
            if (apiKey == null || apiKey.isEmpty()) {
                result.put("success", false);
                result.put("message", "API 密钥不能为空");
                return null;
            }
            return "Bearer " + apiKey;
        }
        if ("oauth".equals(authType)) {
            String token = authConfig.get("clientSecret");
            if (token == null || token.isEmpty()) {
                token = authConfig.get("token");
            }
            if (token == null || token.isEmpty()) {
                result.put("success", false);
                result.put("message", "OAuth Token 不能为空");
                return null;
            }
            return "Bearer " + token;
        }
        result.put("success", false);
        result.put("message", "不支持的认证类型: " + authType);
        return null;
    }

    private int executeGitHubApiRequest(String apiUrl, String authorization) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URI(apiUrl).toURL().openConnection();
        applyConnectionTimeouts(connection);
        connection.setRequestMethod("GET");
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        connection.setRequestProperty("User-Agent", "OpsFlow");
        connection.setRequestProperty("Authorization", authorization);
        int statusCode = connection.getResponseCode();
        connection.disconnect();
        return statusCode;
    }

    private Map<String, Object> buildGitHubTestResult(int statusCode) {
        Map<String, Object> result = new HashMap<>();
        if (statusCode >= 200 && statusCode < 300) {
            result.put("success", true);
            result.put("message", "连接成功，GitHub 服务正常（HTTP " + statusCode + "）");
        } else if (statusCode == 401) {
            result.put("success", false);
            result.put("message", "认证失败，请检查 Personal Access Token 是否有效（HTTP 401）");
        } else if (statusCode == 403) {
            result.put("success", false);
            result.put("message", "访问被拒绝，请检查 Token 权限或 API 限流（HTTP 403）");
        } else if (statusCode == 404) {
            result.put("success", false);
            result.put("message", "GitHub API 不可用，请确认访问地址是否正确（HTTP 404）");
        } else {
            result.put("success", false);
            result.put("message", "连接失败，HTTP 状态码: " + statusCode);
        }
        return result;
    }

    private String resolveGitHubApiUserUrl(String baseUrl) {
        return resolveGitHubApiBaseUrl(baseUrl) + "/user";
    }

    /** github.com 走 api.github.com，GitHub Enterprise 走 {地址}/api/v3 */
    private String resolveGitHubApiBaseUrl(String baseUrl) {
        if ("https://github.com".equalsIgnoreCase(baseUrl)
                || "http://github.com".equalsIgnoreCase(baseUrl)) {
            return "https://api.github.com";
        }
        return baseUrl + "/api/v3";
    }

    /**
     * 「无需认证」的 GitHub / GitLab 组件：不带任何凭据请求一个允许匿名的接口
     * （GitHub 的 /meta、GitLab 的公开项目列表），能通说明地址可用、匿名可读公开仓库。
     */
    private Map<String, Object> testGitAnonymously(String type, String url) {
        Map<String, Object> result = new HashMap<>();
        boolean github = "github".equals(type);
        String name = github ? "GitHub" : "GitLab";
        try {
            String baseUrl = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
            String apiUrl = github
                    ? resolveGitHubApiBaseUrl(baseUrl) + "/meta"
                    : baseUrl + "/api/v4/projects?per_page=1&simple=true";

            HttpURLConnection connection = (HttpURLConnection) new URI(apiUrl).toURL().openConnection();
            applyConnectionTimeouts(connection);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Accept", github ? "application/vnd.github+json" : "application/json");
            connection.setRequestProperty("User-Agent", "OpsFlow");
            int statusCode = connection.getResponseCode();
            connection.disconnect();

            if (statusCode >= 200 && statusCode < 300) {
                result.put("success", true);
                result.put("message", "连接成功，" + name + " 服务正常（匿名访问，只能读取公开仓库；HTTP " + statusCode + "）");
            } else if (github && statusCode == 403) {
                result.put("success", false);
                result.put("message", "访问被拒绝（HTTP 403）：可能是匿名访问被 GitHub 限流，或该地址不允许匿名访问，请关联凭据或填写认证信息");
            } else if (statusCode == 401 || statusCode == 403) {
                result.put("success", false);
                result.put("message", "该 " + name + " 不允许匿名访问（HTTP " + statusCode + "），请关联凭据或填写认证信息");
            } else if (statusCode == 404) {
                result.put("success", false);
                result.put("message", name + " API 不可用，请确认访问地址是否正确（HTTP 404）");
            } else {
                result.put("success", false);
                result.put("message", "连接失败，HTTP 状态码: " + statusCode);
            }
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", "连接失败: " + e.getMessage());
        }
        return result;
    }
    
    /**
     * 通用 Git 组件的检测：GET 组件地址（不带凭据、不跟随跳转），收到任何 HTTP 响应（含 401、403）就算地址可达。
     * 组件地址通常是 https://gitee.com 这类服务地址，不是具体仓库，凭据是否有效要到服务里取分支（git ls-remote）时才知道。
     */
    private Map<String, Object> testGenericGitReachable(String url) {
        Map<String, Object> result = new HashMap<>();
        String lower = url.toLowerCase();
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            result.put("success", false);
            result.put("message", "通用 Git 组件的访问地址请填 http:// 或 https:// 开头的服务地址，如 https://gitee.com；"
                    + "SSH 仓库地址在服务的仓库路径里填");
            return result;
        }
        try {
            HttpURLConnection connection = (HttpURLConnection) new URI(url).toURL().openConnection();
            applyConnectionTimeouts(connection);
            connection.setReadTimeout(genericGitReadTimeoutMs);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("User-Agent", "OpsFlow");
            int statusCode = connection.getResponseCode();
            connection.disconnect();
            result.put("success", true);
            result.put("message", "地址可访问（HTTP " + statusCode + "）；凭据是否有效，在服务里取分支时校验");
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", "地址无法访问: " + e.getMessage());
        }
        return result;
    }

    /**
     * 测试K8s连接
     */
    private Map<String, Object> testK8sConnection(String url, String authType, Map<String, String> authConfig) {
        Map<String, Object> result = new HashMap<>();
        
        try {
            // TODO: 实现K8s连接测试
            // 这里需要根据K8s的配置进行测试
            result.put("success", false);
            result.put("message", "K8s连接测试功能待实现");
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", "连接失败: " + e.getMessage());
        }
        
        return result;
    }

    private ComponentDTO getComponentDTO(Component component) {
        ComponentDTO dto = new ComponentDTO();
        BeanUtils.copyProperties(component, dto, "authConfig");
        
        // 解析authConfig JSON
        try {
            if (component.getAuthConfig() != null && !component.getAuthConfig().isEmpty()) {
                Map<String, String> authConfig = objectMapper.readValue(
                    component.getAuthConfig(),
                    new TypeReference<Map<String, String>>() {}
                );
                // 密钥类字段只返回掩码；前端原样回传掩码时 applyAuthFromRequest 会保留旧值
                for (Map.Entry<String, String> entry : authConfig.entrySet()) {
                    if (SECRET_AUTH_KEYS.contains(entry.getKey())
                            && entry.getValue() != null && !entry.getValue().isEmpty()) {
                        entry.setValue(SECRET_MASK);
                    }
                }
                dto.setAuthConfig(authConfig);
            }
        } catch (Exception e) {
            // 忽略解析错误
        }

        if (component.getCredentialId() != null) {
            com.opsflow.api.dto.CredentialDTO credential = credentialService.getById(component.getCredentialId());
            if (credential != null) {
                dto.setCredentialName(credential.getName());
            }
        }
        
        return dto;
    }

    private void validateComponentAuth(ComponentDTO request) {
        if (request.getCredentialId() != null) {
            com.opsflow.api.dto.CredentialDTO credential = credentialService.getById(request.getCredentialId());
            if (credential == null) {
                throw new IllegalArgumentException("关联的凭据不存在");
            }
            if (credential.getStatus() == null || credential.getStatus() != 1) {
                throw new IllegalArgumentException("关联的凭据未启用");
            }
            return;
        }
        if (request.getAuthType() == null || request.getAuthType().trim().isEmpty()) {
            throw new IllegalArgumentException("请选择凭据或填写认证类型");
        }
    }

    /** 手填认证（没选钥匙串）各类型必填的项，与组件表单上带星号的字段一致 */
    private static final Map<String, String[][]> REQUIRED_AUTH_CONFIG = new HashMap<>();

    static {
        REQUIRED_AUTH_CONFIG.put("api_key", new String[][]{{"apiKey", "API Key"}});
        REQUIRED_AUTH_CONFIG.put("username_password", new String[][]{{"username", "用户名"}, {"password", "密码"}});
        REQUIRED_AUTH_CONFIG.put("token", new String[][]{{"token", "Token"}});
        REQUIRED_AUTH_CONFIG.put("oauth", new String[][]{{"clientId", "Client ID"}, {"clientSecret", "Client Secret"}});
    }

    /**
     * 校验合并后的手填认证配置（修改时密钥留空表示沿用旧值，旧值算数）。选了钥匙串时不校验。
     * 非密钥项保存 trim 后的值，密钥原样保存。
     */
    private void validateManualAuthConfig(Component component) {
        if (component.getCredentialId() != null || component.getAuthType() == null) {
            return;
        }
        String[][] required = REQUIRED_AUTH_CONFIG.get(component.getAuthType().trim());
        if (required == null) {
            return;
        }
        Map<String, String> config;
        try {
            config = parseAuthConfig(component.getAuthConfig());
        } catch (Exception e) {
            throw new BusinessException("认证配置格式错误");
        }
        for (String[] item : required) {
            String value = config.get(item[0]);
            if (SECRET_AUTH_KEYS.contains(item[0])) {
                RequiredFields.requireSecret(value, item[1]);
            } else {
                config.put(item[0], RequiredFields.requireText(value, item[1]));
            }
        }
        try {
            component.setAuthConfig(objectMapper.writeValueAsString(config));
        } catch (Exception e) {
            // 配置是上面解析、校验过的，写回失败属于服务端故障（500），不是调用方的错
            throw new IllegalStateException("保存认证配置失败：服务端序列化出错", e);
        }
    }

    private void applyAuthFromRequest(Component component, ComponentDTO request) throws Exception {
        if (request.getCredentialId() != null) {
            com.opsflow.api.dto.CredentialDTO credential = credentialService.getById(request.getCredentialId());
            if (credential == null) {
                throw new IllegalArgumentException("关联的凭据不存在");
            }
            component.setCredentialId(request.getCredentialId());
            component.setAuthType(mapCredentialTypeToAuthType(credential.getCredentialType()));
            component.setAuthConfig(null);
            return;
        }

        String previousAuthType = component.getAuthType();
        String authType = request.getAuthType() == null ? null : request.getAuthType().trim();
        if (!ComponentAuthTypes.isSupported(authType)) {
            throw new BusinessException("不支持的认证类型: " + request.getAuthType());
        }
        component.setCredentialId(null);
        component.setAuthType(authType);
        if (ComponentAuthTypes.isNone(authType)) {
            component.setAuthConfig(null);
            return;
        }

        // 只留新类型用得到的字段，换了类型或改成无需认证时旧密钥不能残留
        Set<String> allowedKeys = ComponentAuthTypes.allowedConfigKeys(authType);
        boolean sameAuthType = authType.equals(previousAuthType);
        Map<String, String> oldAuthConfig = sameAuthType ? parseAuthConfig(component.getAuthConfig()) : new HashMap<>();

        if (request.getAuthConfig() == null || request.getAuthConfig().isEmpty()) {
            // 没带认证字段（如只改名称）：同类型沿用旧配置，换了类型则清空，交给必填校验
            oldAuthConfig.keySet().retainAll(allowedKeys);
            component.setAuthConfig(oldAuthConfig.isEmpty() ? null : objectMapper.writeValueAsString(oldAuthConfig));
            return;
        }

        Map<String, String> newAuthConfig = new HashMap<>(request.getAuthConfig());
        // 密钥类字段留空或为掩码 → 保留原值（同一认证类型下）
        for (String key : SECRET_AUTH_KEYS) {
            String value = newAuthConfig.get(key);
            boolean unchanged = value == null || value.isEmpty() || SECRET_MASK.equals(value);
            if (!unchanged) {
                continue;
            }
            if (oldAuthConfig.containsKey(key)) {
                newAuthConfig.put(key, oldAuthConfig.get(key));
            } else if (value != null && SECRET_MASK.equals(value)) {
                newAuthConfig.remove(key);
            }
        }
        newAuthConfig.keySet().retainAll(allowedKeys);
        component.setAuthConfig(objectMapper.writeValueAsString(newAuthConfig));
    }

    private Map<String, String> parseAuthConfig(String authConfigJson) throws Exception {
        if (authConfigJson == null || authConfigJson.trim().isEmpty()) {
            return new HashMap<>();
        }
        return objectMapper.readValue(authConfigJson, new TypeReference<Map<String, String>>() {});
    }

    private String mapCredentialTypeToAuthType(String credentialType) {
        if (credentialType == null) {
            return "token";
        }
        switch (credentialType) {
            case "username_password":
            case "token":
            case "api_key":
            case "oauth":
            case "kubeconfig":
            case "ssh_key":
                return credentialType;
            case "ssh_password":
                return "username_password";
            default:
                return credentialType;
        }
    }
}

