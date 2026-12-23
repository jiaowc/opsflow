package com.opsflow.web.controller;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.integration.registry.ImageRegistryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.opsflow.web.security.RequiresPermission;

/**
 * Harbor 镜像仓库 REST 接口（旧路径，保留兼容；新代码用 /api/registry/*，见 {@link RegistryController}）。
 * 实际作用于默认镜像仓库，可以是 Harbor 或通用 Registry v2。
 * <p>
 * 提供 Registry 地址、项目/仓库/标签浏览及服务版本查询；
 * 扩展（如企业版上线任务）依赖此处返回的 Registry 主机名把模块规范化为完整镜像地址。
 * </p>
 */
@RestController
@RequestMapping("/api/harbor")
public class HarborController {

    @Autowired
    private ImageRegistryService imageRegistryService;

    /**
     * 获取 Harbor Registry 主机名，用于前端拼接完整镜像地址。
     *
     * @return 包含 registry 字段的映射
     * @throws BusinessException Harbor 凭据未配置时
     */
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

    /**
     * 获取 Harbor 项目列表。
     *
     * @return 项目名称列表
     */
    @RequiresPermission({"deploy:view", "deploy:create"})
    @GetMapping("/projects")
    public List<String> getProjects() {
        try {
            return imageRegistryService.listNamespaces();
        } catch (Exception e) {
            throw new BusinessException("获取Harbor项目失败: " + e.getMessage());
        }
    }

    /**
     * 获取指定项目下的仓库（镜像名）列表。
     *
     * @param project Harbor 项目名
     * @return 仓库名称列表
     */
    @RequiresPermission({"deploy:view", "deploy:create"})
    @GetMapping("/projects/{project}/repositories")
    public List<String> getRepositories(@PathVariable String project) {
        try {
            return imageRegistryService.listRepositories(project);
        } catch (Exception e) {
            throw new BusinessException("获取Harbor仓库失败: " + e.getMessage());
        }
    }

    /**
     * 获取指定项目与仓库的镜像标签列表。
     *
     * @param project Harbor 项目名
     * @param repository 仓库名（可含子路径）
     * @return 标签列表
     */
    @RequiresPermission({"deploy:view", "deploy:create"})
    @GetMapping("/projects/{project}/repositories/{repository}/tags")
    public List<String> getRepositoryTags(@PathVariable String project,
                                          @PathVariable String repository) {
        try {
            return imageRegistryService.listTags(project, repository);
        } catch (Exception e) {
            throw new BusinessException("获取Harbor标签失败: " + e.getMessage());
        }
    }

    /**
     * 获取镜像列表；指定项目时仅返回该项目，否则遍历全部项目。
     *
     * @param project 可选，Harbor 项目名
     * @return 镜像全名列表
     */
    @RequiresPermission({"deploy:view", "deploy:create", "pipeline:view"})
    @GetMapping("/images")
    public List<String> getImages(@RequestParam(required = false) String project) {
        try {
            if (project != null && !project.isEmpty()) {
                return imageRegistryService.listImages(project);
            }
            List<String> allImages = new ArrayList<>();
            for (String proj : imageRegistryService.listNamespaces()) {
                allImages.addAll(imageRegistryService.listImages(proj));
            }
            return allImages;
        } catch (Exception e) {
            throw new BusinessException("获取Harbor镜像失败: " + e.getMessage());
        }
    }

    /**
     * 获取指定镜像的标签列表。
     *
     * @param imageName 镜像/仓库名
     * @param project 可选，Harbor 项目名
     * @return 标签列表
     */
    @RequiresPermission({"deploy:view", "deploy:create", "pipeline:view", "pipeline:rollback", "pipeline:rollback:nonprod"})
    @GetMapping("/images/{imageName}/tags")
    public List<String> getImageTags(@PathVariable String imageName,
                                     @RequestParam(required = false) String project) {
        try {
            return imageRegistryService.listTags(project, imageName);
        } catch (Exception e) {
            throw new BusinessException("获取Harbor标签失败: " + e.getMessage());
        }
    }

    /**
     * 根据服务名查询可用版本（镜像 tag）列表。
     * <p>推荐指定 project 以缩小查找范围；未指定时遍历所有项目。</p>
     *
     * @param serviceName 服务 code 或仓库名
     * @param project 可选，Harbor 项目名
     * @return 去重后按推送时间倒序的版本列表
     */
    @RequiresPermission({"deploy:view", "deploy:create"})
    @GetMapping("/service/{serviceName}/versions")
    public List<String> getServiceVersions(@PathVariable String serviceName,
                                           @RequestParam(required = false) String project) {
        try {
            return imageRegistryService.listServiceVersions(serviceName, project);
        } catch (Exception e) {
            throw new BusinessException("获取服务版本失败: " + e.getMessage());
        }
    }
}
