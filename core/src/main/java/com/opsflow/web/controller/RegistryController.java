package com.opsflow.web.controller;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.model.Component;
import com.opsflow.integration.registry.ImageRegistryService;
import com.opsflow.web.security.RequiresPermission;
import com.opsflow.web.support.PartialListHeader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 镜像仓库 REST 接口（Harbor、通用 Registry v2），作用于默认镜像仓库。
 * 旧路径 /api/harbor/* 保留兼容。
 */
@RestController
@RequestMapping("/api/registry")
public class RegistryController {

    @Autowired
    private ImageRegistryService imageRegistryService;

    /** 默认仓库地址（${registry} 的值），前端拼完整镜像地址用 */
    @RequiresPermission({"deploy:view", "deploy:create", "pipeline:view"})
    @GetMapping("/registry")
    public Map<String, String> getRegistry() {
        String registry = imageRegistryService.getRegistryHost(null);
        if (registry == null || registry.trim().isEmpty()) {
            throw new BusinessException("无法解析镜像仓库地址，请在「凭据与集成 → 组件」中配置镜像仓库");
        }
        Map<String, String> result = new HashMap<>();
        result.put("registry", registry.trim());
        return result;
    }

    /** 默认仓库的类型和能力：能否列命名空间 / 仓库（不能时前端改为手填命名空间） */
    @RequiresPermission({"deploy:view", "deploy:create", "pipeline:view", "credential:manage"})
    @GetMapping("/capabilities")
    public Map<String, Object> capabilities() {
        Map<String, Object> result = new LinkedHashMap<>();
        Component component = imageRegistryService.resolveDefaultComponent();
        result.put("configured", component != null);
        result.put("type", component == null ? null : imageRegistryService.defaultType());
        result.put("componentId", component == null ? null : component.getId());
        result.put("componentName", component == null ? null : component.getName());
        result.put("registry", component == null ? null : imageRegistryService.getRegistryHost(null));
        result.put("supportsBrowse", imageRegistryService.supportsBrowse());
        result.put("configuredDefaultId", imageRegistryService.configuredDefaultId());
        return result;
    }

    /** 支持的仓库类型（组件页下拉用）：type → 显示名 */
    @RequiresPermission("credential:manage")
    @GetMapping("/types")
    public Map<String, String> types() {
        return imageRegistryService.registryTypes();
    }

    /** 设为默认仓库；componentId 为空表示清除指定，回到「最新的镜像仓库组件」 */
    @RequiresPermission("credential:manage")
    @PutMapping("/default")
    public Map<String, Object> setDefault(@RequestBody(required = false) Map<String, Object> body) {
        Object raw = body == null ? null : body.get("componentId");
        Long componentId = null;
        if (raw != null && !String.valueOf(raw).trim().isEmpty()) {
            try {
                componentId = Long.valueOf(String.valueOf(raw).trim());
            } catch (NumberFormatException e) {
                throw new BusinessException("组件 ID 无效");
            }
        }
        try {
            imageRegistryService.setDefaultComponent(componentId);
        } catch (RuntimeException e) {
            throw new BusinessException(e.getMessage());
        }
        return capabilities();
    }

    @RequiresPermission({"deploy:view", "deploy:create"})
    @GetMapping("/namespaces")
    public List<String> namespaces() {
        return call(imageRegistryService::listNamespaces, "获取命名空间失败: ");
    }

    @RequiresPermission({"deploy:view", "deploy:create"})
    @GetMapping("/namespaces/{namespace}/repositories")
    public List<String> repositories(@PathVariable String namespace) {
        return call(() -> imageRegistryService.listRepositories(namespace), "获取仓库失败: ");
    }

    @RequiresPermission({"deploy:view", "deploy:create", "pipeline:view", "pipeline:rollback", "pipeline:rollback:nonprod"})
    @GetMapping("/namespaces/{namespace}/repositories/{repository}/tags")
    public List<String> tags(@PathVariable String namespace, @PathVariable String repository) {
        return call(() -> imageRegistryService.listTags(namespace, repository), "获取标签失败: ");
    }

    /** 服务可用版本；不能浏览的仓库必须传 namespace */
    @RequiresPermission({"deploy:view", "deploy:create"})
    @GetMapping("/service/{serviceName}/versions")
    public List<String> serviceVersions(@PathVariable String serviceName,
                                        @RequestParam(required = false) String namespace) {
        return call(() -> imageRegistryService.listServiceVersions(serviceName, namespace), "获取服务版本失败: ");
    }

    private static <T> List<T> call(Supplier<List<T>> action, String errorPrefix) {
        try {
            List<T> result = PartialListHeader.mark(action.get());
            return result == null ? new ArrayList<>() : result;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(errorPrefix + e.getMessage());
        }
    }
}
