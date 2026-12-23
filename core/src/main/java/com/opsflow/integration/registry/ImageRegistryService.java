package com.opsflow.integration.registry;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.service.SystemConfigService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 镜像仓库门面：选定默认仓库组件，按组件类型分派到 {@link ImageRegistryProvider}。
 * 流水线步骤、上线任务、接口层都只依赖本类。
 */
@Slf4j
@Service
public class ImageRegistryService {

    /** system_config 里保存默认仓库的位置（config_type / config_key） */
    public static final String CONFIG_TYPE = "image_registry";
    public static final String CONFIG_KEY_DEFAULT = "defaultComponentId";

    @Autowired
    private ComponentMapper componentMapper;

    @Autowired
    private SystemConfigService systemConfigService;

    private final Map<String, ImageRegistryProvider> providers = new LinkedHashMap<>();

    @Autowired
    public void setProviders(List<ImageRegistryProvider> providerList) {
        providers.clear();
        if (providerList != null) {
            for (ImageRegistryProvider provider : providerList) {
                providers.put(provider.type(), provider);
            }
        }
    }

    /** 是否镜像仓库类组件（组件检测、默认仓库候选用） */
    public boolean isRegistryType(String componentType) {
        return componentType != null && providers.containsKey(componentType.trim().toLowerCase());
    }

    /** 已注册的仓库类型 → 显示名 */
    public Map<String, String> registryTypes() {
        Map<String, String> types = new LinkedHashMap<>();
        providers.forEach((type, provider) -> types.put(type, provider.displayName()));
        return types;
    }

    /**
     * 指定组件（启用的仓库类组件）优先，否则取默认仓库。
     *
     * @return 没有可用组件时返回 null
     */
    public Component resolveComponent(Long componentId) {
        if (componentId != null) {
            Component component = componentMapper.selectById(componentId);
            if (component != null && isEnabled(component) && isRegistryType(component.getType())) {
                return component;
            }
            log.warn("镜像仓库组件不存在或已禁用: componentId={}", componentId);
        }
        return resolveDefaultComponent();
    }

    /**
     * 默认仓库：系统配置里指定且仍启用的仓库类组件；没指定或已失效时取最新的一条（与旧版「最新的 Harbor 组件」一致）。
     */
    public Component resolveDefaultComponent() {
        List<Component> candidates = listEnabledRegistryComponents();
        if (candidates.isEmpty()) {
            return null;
        }
        Long configured = configuredDefaultId();
        if (configured != null) {
            for (Component component : candidates) {
                if (configured.equals(component.getId())) {
                    return component;
                }
            }
        }
        return candidates.get(0);
    }

    /** 系统配置里指定的默认仓库组件 ID；没配或不是数字时返回 null */
    public Long configuredDefaultId() {
        String value = systemConfigService == null ? null : systemConfigService.get(CONFIG_TYPE, CONFIG_KEY_DEFAULT);
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            log.warn("默认镜像仓库配置不是有效的组件 ID: {}", value);
            return null;
        }
    }

    /**
     * 设为默认仓库；传 null 清除指定，回到「最新的一条」。
     *
     * @throws RegistryException 组件不存在、已禁用或不是镜像仓库
     */
    public void setDefaultComponent(Long componentId) {
        if (componentId != null) {
            Component component = componentMapper.selectById(componentId);
            if (component == null || !isEnabled(component) || !isRegistryType(component.getType())) {
                throw new RegistryException("只能把启用的镜像仓库组件设为默认");
            }
        }
        systemConfigService.save(CONFIG_TYPE, CONFIG_KEY_DEFAULT, componentId == null ? "" : String.valueOf(componentId),
                "默认镜像仓库组件 ID（空表示取最新的镜像仓库组件）");
    }

    /** 启用的仓库类组件，按创建时间倒序 */
    public List<Component> listEnabledRegistryComponents() {
        if (providers.isEmpty()) {
            return Collections.emptyList();
        }
        QueryWrapper<Component> wrapper = new QueryWrapper<>();
        wrapper.in("type", providers.keySet());
        wrapper.eq("status", 1);
        wrapper.orderByDesc("create_time");
        List<Component> list = componentMapper.selectList(wrapper);
        return list == null ? Collections.emptyList() : list;
    }

    /**
     * 镜像主机对应的组件（docker login 按主机登录）：同一主机有多个组件时优先默认仓库，否则取最新的；
     * 没有匹配时回退到默认仓库。
     */
    public Component resolveComponentForHost(String registryHost) {
        Component matched = preferDefault(componentsForHost(registryHost));
        return matched != null ? matched : resolveDefaultComponent();
    }

    /**
     * 镜像全名对应的组件：同一主机里按「主机/路径前缀」最长匹配（如 docker.io/team 与 docker.io/other），
     * 一样长时优先默认仓库；前缀都不匹配时同 {@link #resolveComponentForHost}。
     */
    public Component resolveComponentForImage(String imageFullName) {
        ImageRef ref = ImageRef.parse(imageFullName);
        List<Component> sameHost = componentsForHost(ref.getRegistry());
        String image = RegistryAddress.stripScheme(imageFullName == null ? "" : imageFullName.trim());
        Long configured = configuredDefaultId();
        Component best = null;
        int bestLength = -1;
        for (Component component : sameHost) {
            String prefix = registryPrefixOf(component);
            if (prefix == null || !image.startsWith(prefix + "/")) {
                continue;
            }
            boolean longer = prefix.length() > bestLength;
            boolean tieWithDefault = prefix.length() == bestLength && component.getId().equals(configured);
            if (longer || tieWithDefault) {
                best = component;
                bestLength = prefix.length();
            }
        }
        return best != null ? best : resolveComponentForHost(ref.getRegistry());
    }

    private List<Component> componentsForHost(String registryHost) {
        if (registryHost == null || registryHost.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String host = registryHost.trim();
        List<Component> matches = new ArrayList<>();
        for (Component component : listEnabledRegistryComponents()) {
            if (host.equalsIgnoreCase(RegistryAddress.extractHost(component.getUrl()))) {
                matches.add(component);
            }
        }
        return matches;
    }

    /** 候选里有指定的默认仓库就用它，否则取第一条（最新的） */
    private Component preferDefault(List<Component> candidates) {
        if (candidates.isEmpty()) {
            return null;
        }
        Long configured = configuredDefaultId();
        for (Component component : candidates) {
            if (component.getId() != null && component.getId().equals(configured)) {
                return component;
            }
        }
        return candidates.get(0);
    }

    /** 组件对应的连接信息；组件为空时返回 null */
    public RegistryConnection connect(Component component) {
        if (component == null) {
            return null;
        }
        RegistryConnection connection = provider(component).connect(component);
        if (!provider(component).usesPathPrefix()) {
            connection.setPathPrefix("");
        } else if (connection.getPathPrefix() == null || connection.getPathPrefix().isEmpty()) {
            connection.setPathPrefix(RegistryAddress.extractPathPrefix(component.getUrl()));
        }
        return connection;
    }

    /**
     * ${harbor} / ${registry} 的取值：仓库主机，通用 v2 组件带上地址里的路径前缀。
     *
     * @return 未配置仓库时返回 null
     */
    public String getRegistryHost(Long componentId) {
        return registryPrefixOf(resolveComponent(componentId));
    }

    /** 组件对应的镜像地址前缀：主机，通用 v2 再带上地址里的路径前缀 */
    private String registryPrefixOf(Component component) {
        if (component == null || component.getUrl() == null) {
            return null;
        }
        ImageRegistryProvider provider = provider(component);
        String host = RegistryAddress.extractHost(component.getUrl());
        if (host == null || !provider.usesPathPrefix()) {
            return host;
        }
        String prefix = RegistryAddress.extractPathPrefix(component.getUrl());
        return prefix.isEmpty() ? host : host + "/" + prefix;
    }

    /**
     * 远程 shell 里执行的 docker login 前缀（含 &&）；没有凭据时返回空串，由调用方提示。
     * 密码走 --password-stdin，不出现在命令行参数里。
     *
     * @param registry    docker login 目标；为空时用组件地址
     * @param componentId 指定组件；为空时按 registry 主机匹配组件，再回退到默认仓库
     */
    public String buildDockerLoginPrefix(String registry, Long componentId) {
        Component component = componentId != null ? resolveComponent(componentId) : resolveComponentForHost(registry);
        if (registry == null || registry.trim().isEmpty()) {
            registry = component != null ? RegistryAddress.extractHost(component.getUrl()) : null;
        }
        if (registry == null || registry.trim().isEmpty() || component == null) {
            return "";
        }
        RegistryConnection connection = connect(component);
        if (connection == null || !connection.hasCredentials()) {
            return "";
        }
        return "echo " + NodeCommandHelper.shellQuote(connection.getPassword())
                + " | docker login -u " + NodeCommandHelper.shellQuote(connection.getUsername())
                + " --password-stdin " + NodeCommandHelper.shellQuote(registry.trim())
                + " && ";
    }

    /** 镜像是否已在仓库里；未配置仓库或查询失败按不存在 */
    public boolean verifyImagePushed(String imageFullName) {
        ImageRef ref = ImageRef.parse(imageFullName);
        Component component = resolveComponentForImage(imageFullName);
        if (component == null) {
            return false;
        }
        try {
            return provider(component).imageExists(connect(component), ref);
        } catch (Exception e) {
            log.debug("校验镜像失败: {}", imageFullName, e);
            return false;
        }
    }

    /** 默认仓库能否列命名空间 / 仓库 */
    public boolean supportsBrowse() {
        Component component = resolveDefaultComponent();
        return component != null && provider(component).supportsBrowse();
    }

    public List<String> listNamespaces() {
        Component component = requireDefault();
        return provider(component).listNamespaces(connect(component));
    }

    public List<String> listRepositories(String namespace) {
        Component component = requireDefault();
        return provider(component).listRepositories(connect(component), namespace);
    }

    public List<String> listTags(String namespace, String repository) {
        Component component = requireDefault();
        RegistryConnection connection = connect(component);
        return provider(component).listTags(connection, withPathPrefix(connection, namespace), repository);
    }

    /**
     * 地址带路径前缀（如 docker.io/myorg）时，镜像推在 前缀/命名空间/服务 下（${registry} 已含前缀），
     * 查标签的命名空间也要带上前缀；已经带了的不重复拼。Harbor 没有前缀，原样返回。
     */
    static String withPathPrefix(RegistryConnection connection, String namespace) {
        String ns = namespace == null ? "" : namespace.trim();
        String prefix = connection == null || connection.getPathPrefix() == null ? "" : connection.getPathPrefix();
        if (prefix.isEmpty() || ns.equals(prefix) || ns.startsWith(prefix + "/")) {
            return ns;
        }
        return ns.isEmpty() ? prefix : prefix + "/" + ns;
    }

    /**
     * 服务的可用版本（镜像 tag）：仓库名等于服务名或以 /服务名 结尾。
     * <p>能浏览的仓库（Harbor）在命名空间内匹配仓库，不指定命名空间时遍历全部；
     * 不能浏览的仓库必须指定命名空间，直接查 namespace/服务名。</p>
     */
    public List<String> listServiceVersions(String serviceName, String namespace) {
        Component component = requireDefault();
        ImageRegistryProvider provider = provider(component);
        RegistryConnection connection = connect(component);
        String ns = namespace == null ? "" : namespace.trim();
        if (!provider.supportsBrowse()) {
            return ns.isEmpty() ? Collections.emptyList()
                    : provider.listTags(connection, withPathPrefix(connection, ns), serviceName);
        }
        if (!ns.isEmpty()) {
            return versionsInNamespace(provider, connection, ns, serviceName);
        }
        List<String> namespaces = provider.listNamespaces(connection);
        String reason = PartialList.reasonOf(namespaces);
        List<String> all = new ArrayList<>();
        for (String each : namespaces) {
            List<String> versions = versionsInNamespace(provider, connection, each, serviceName);
            reason = reason != null ? reason : PartialList.reasonOf(versions);
            for (String tag : versions) {
                if (!all.contains(tag)) {
                    all.add(tag);
                }
            }
        }
        return reason == null ? all : PartialList.truncated(all, reason);
    }

    /** 仓库列表或标签列表任一没取全，结果就标明没取全（服务的仓库可能在没取到的那部分里） */
    private static List<String> versionsInNamespace(ImageRegistryProvider provider, RegistryConnection connection,
                                                    String namespace, String serviceName) {
        List<String> repositories = provider.listRepositories(connection, namespace);
        String matched = null;
        for (String repo : repositories) {
            if (serviceName.equals(repo) || repo.endsWith("/" + serviceName)) {
                matched = repo;
                break;
            }
        }
        // 兼容：仓库名直接等于服务名
        List<String> tags = provider.listTags(connection, namespace, matched != null ? matched : serviceName);
        return PartialList.reasonOf(tags) != null ? tags : PartialList.sameCompleteness(repositories, tags);
    }

    /** 命名空间下全部镜像全名（host/namespace/repo:tag） */
    public List<String> listImages(String namespace) {
        Component component = requireDefault();
        ImageRegistryProvider provider = provider(component);
        RegistryConnection connection = connect(component);
        String registry = RegistryAddress.stripScheme(component.getUrl());
        while (registry.endsWith("/")) {
            registry = registry.substring(0, registry.length() - 1);
        }
        List<String> repositories = provider.listRepositories(connection, namespace);
        String reason = PartialList.reasonOf(repositories);
        List<String> images = new ArrayList<>();
        for (String repo : repositories) {
            List<String> tags = provider.listTags(connection, namespace, repo);
            reason = reason != null ? reason : PartialList.reasonOf(tags);
            for (String tag : tags) {
                images.add(registry + "/" + namespace + "/" + repo + ":" + tag);
            }
        }
        return reason == null ? images : PartialList.truncated(images, reason);
    }

    /** 组件页「检测」 */
    public Map<String, Object> testConnection(Component component) {
        ImageRegistryProvider provider = component == null ? null : providers.get(normalizeType(component.getType()));
        if (provider == null) {
            Map<String, Object> result = new HashMap<>();
            result.put("success", false);
            result.put("message", "暂不支持该组件类型的连接测试: " + (component == null ? "" : component.getType()));
            return result;
        }
        return provider.testConnection(component);
    }

    /** 默认仓库的类型，未配置时返回 null */
    public String defaultType() {
        Component component = resolveDefaultComponent();
        return component == null ? null : normalizeType(component.getType());
    }

    private Component requireDefault() {
        Component component = resolveDefaultComponent();
        if (component == null) {
            throw new RegistryException("未找到启用的镜像仓库组件，请在「凭据与集成 → 组件」中配置");
        }
        return component;
    }

    private ImageRegistryProvider provider(Component component) {
        ImageRegistryProvider provider = providers.get(normalizeType(component.getType()));
        return Objects.requireNonNull(provider, "未知的镜像仓库类型: " + component.getType());
    }

    private static String normalizeType(String type) {
        return type == null ? null : type.trim().toLowerCase();
    }

    private static boolean isEnabled(Component component) {
        return component.getStatus() != null && component.getStatus() == 1;
    }
}
