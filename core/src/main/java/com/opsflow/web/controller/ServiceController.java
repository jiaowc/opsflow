package com.opsflow.web.controller;

import com.opsflow.integration.git.GitRepoUrlPolicy;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.opsflow.common.exception.NotFoundException;
import com.opsflow.api.dto.GitRefBatchRequest;
import com.opsflow.api.dto.ServiceDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.util.RequiredFields;
import com.opsflow.common.util.UserDisplayName;
import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.mapper.ServiceMapper;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.dao.model.Service;
import com.opsflow.integration.pipeline.ArtifactCollector;
import com.opsflow.dao.model.User;
import com.opsflow.service.PermissionService;
import com.opsflow.service.ProjectAccessService;
import com.opsflow.service.reference.ResourceDeletionGuard;
import com.opsflow.spi.ResourceReferenceChecker;
import com.opsflow.dao.mapper.ProjectMapper;
import com.opsflow.dao.model.Project;
import com.opsflow.service.ServiceGitRefService;
import com.opsflow.service.util.GitRepoPathResolver;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import com.opsflow.web.security.RequiresPermission;
import com.opsflow.web.security.SessionPermissionResolver;

import jakarta.servlet.http.HttpSession;

/**
 * 服务管理控制器
 */
@RestController
@RequestMapping("/api/service")
public class ServiceController {

    private static final String GIT_COMPONENT_REQUIRED = "仅支持关联 Git 类组件（GitLab、GitHub、通用 Git）";

    @Autowired
    private ServiceMapper serviceMapper;

    @Autowired
    private ComponentMapper componentMapper;

    @Autowired
    private ServiceGitRefService serviceGitRefService;

    @Autowired
    private ProjectAccessService projectAccessService;

    @Autowired
    private ResourceDeletionGuard deletionGuard;

    @Autowired
    private ProjectMapper projectMapper;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private PermissionService permissionService;

    @Autowired
    private SessionPermissionResolver sessionPermissionResolver;

    /**
     * 创建服务
     */
    @RequiresPermission("service:manage")
    @PostMapping("/create")
    public ServiceDTO createService(@RequestBody ServiceDTO request) {
        if (request.getProjectId() == null || projectMapper.selectById(request.getProjectId()) == null) {
            throw new BusinessException("请选择所属项目");
        }
        projectAccessService.assertCanOperateProject(request.getProjectId());
        Service service = new Service();
        applyServiceFields(service, request, true);
        service.setProjectId(request.getProjectId());
        service.setOwnerUserId(request.getOwnerUserId());
        service.setStatus(request.getStatus() != null ? request.getStatus() : 1);
        service.setCreateTime(LocalDateTime.now());
        service.setUpdateTime(LocalDateTime.now());
        serviceMapper.insert(service);

        return toDto(service);
    }

    /**
     * 查询服务列表（仅当前用户可见项目的服务）
     *
     * @param projectId 为空表示「我的全部项目」
     */
    @RequiresPermission({"service:view", "service:manage", "deploy:create", "pipeline:view"})
    @GetMapping("/list")
    public List<ServiceDTO> listServices(@RequestParam(required = false) Long projectId) {
        Set<Long> serviceIds = projectAccessService.accessibleServiceIds(projectId);
        if (serviceIds != null && serviceIds.isEmpty()) {
            return java.util.Collections.emptyList();
        }
        QueryWrapper<Service> wrapper = new QueryWrapper<>();
        if (serviceIds != null) {
            wrapper.in("id", serviceIds);
        }
        wrapper.orderByAsc("project_id").orderByAsc("name").orderByAsc("id");
        List<Service> services = serviceMapper.selectList(wrapper);
        Map<Long, String> projectNames = projectMapper.selectList(null).stream()
                .collect(Collectors.toMap(Project::getId, Project::getName));
        return services.stream().map(s -> toDto(s, projectNames)).collect(Collectors.toList());
    }

    /**
     * 查询服务详情
     */
    @RequiresPermission({"service:view", "service:manage"})
    @GetMapping("/{id}")
    public ServiceDTO getService(@PathVariable Long id) {
        Service service = serviceMapper.selectById(id);
        if (service == null) {
            throw new NotFoundException("服务不存在");
        }
        projectAccessService.assertCanViewService(id);
        return toDto(service);
    }

    /**
     * 更新服务；负责人以请求为准（可清空），移动到其他项目需同时有两个项目的操作权限
     */
    @RequiresPermission("service:manage")
    @PutMapping("/{id}")
    public ServiceDTO updateService(@PathVariable Long id, @RequestBody ServiceDTO request) {
        Service service = serviceMapper.selectById(id);
        if (service == null) {
            throw new NotFoundException("服务不存在");
        }
        projectAccessService.assertCanOperateService(id);
        if (request.getProjectId() != null && !request.getProjectId().equals(service.getProjectId())) {
            if (projectMapper.selectById(request.getProjectId()) == null) {
                throw new BusinessException("所属项目不存在");
            }
            projectAccessService.assertCanOperateProject(request.getProjectId());
            service.setProjectId(request.getProjectId());
        }

        applyServiceFields(service, request, false);
        if (request.getStatus() != null) {
            service.setStatus(request.getStatus());
        }
        service.setUpdateTime(LocalDateTime.now());
        serviceMapper.updateById(service);
        // updateById 会忽略 null 字段，清空负责人、构建产物需显式 set
        serviceMapper.update(null, new UpdateWrapper<Service>().eq("id", id).set("owner_user_id", request.getOwnerUserId()));
        if (request.getArtifactPath() != null && service.getArtifactPath() == null) {
            serviceMapper.update(null, new UpdateWrapper<Service>().eq("id", id).set("artifact_path", null));
        }
        service.setOwnerUserId(request.getOwnerUserId());

        return toDto(service);
    }

    /**
     * 获取分支或 Tag 列表。
     * <ul>
     *   <li>传 {@code serviceId}（推荐）：校验能查看该服务所属项目，仓库地址和 Git 组件取自服务，忽略其他参数；</li>
     *   <li>只传 {@code gitRepo}（新建、编辑服务时预览）：需要「服务管理」权限，必须指定 {@code componentId}，
     *       且仓库地址与组件地址一致，组件凭据不会发给组件以外的主机。</li>
     * </ul>
     */
    @RequiresPermission({"service:view", "pipeline:view", "pipeline:run"})
    @GetMapping("/git/refs")
    public List<String> listGitRefs(@RequestParam(required = false) Long serviceId,
                                    @RequestParam(required = false) String gitRepo,
                                    @RequestParam(defaultValue = "branch") String type,
                                    @RequestParam(required = false) Long componentId,
                                    HttpSession session) {
        if (serviceId != null) {
            return serviceGitRefService.listRefsForService(serviceId, type);
        }
        if (!StringUtils.hasText(gitRepo)) {
            throw new BusinessException("请传 serviceId");
        }
        if (componentId == null) {
            throw new BusinessException("按仓库地址查询分支时必须指定 Git 组件（componentId），或改传 serviceId");
        }
        List<String> permissions = sessionPermissionResolver.resolvePermissions(session);
        if (!permissionService.hasAnyPermission(permissions, "service:manage")) {
            throw new BusinessException("按仓库地址查询分支需要「服务管理」权限，请改传 serviceId");
        }
        return serviceGitRefService.listRefsForRepo(gitRepo, type, componentId);
    }

    /**
     * 批量获取分支或 Tag（同一服务同一类型去重，由服务端缓存加速）。
     * 每一项必须传 {@code serviceId}；当前用户看不到的服务、不存在的服务不返回，不整体报错。
     */
    @RequiresPermission({"service:view", "pipeline:view", "pipeline:run"})
    @PostMapping("/git/refs/batch")
    public Map<String, List<String>> listGitRefsBatch(@RequestBody GitRefBatchRequest request) {
        if (request == null || request.getQueries() == null) {
            return new HashMap<>();
        }
        for (GitRefBatchRequest.GitRefQuery query : request.getQueries()) {
            if (query != null && query.getServiceId() == null) {
                throw new BusinessException("批量查询分支请为每一项传 serviceId，不再支持只传仓库地址");
            }
        }
        return serviceGitRefService.listRefsBatch(request.getQueries());
    }

    /**
     * 解析组件地址 + 仓库路径为完整 Git 仓库地址
     */
    @RequiresPermission({"service:view", "service:manage"})
    @GetMapping("/resolve-git-repo")
    public Map<String, Object> resolveGitRepo(@RequestParam Long componentId, @RequestParam String repoPath) {
        Map<String, Object> result = new HashMap<>();
        Component component = componentMapper.selectById(componentId);
        if (component == null) {
            result.put("success", false);
            result.put("message", "关联的 Git 组件不存在");
            return result;
        }
        if (!GitRepoPathResolver.isGitComponentType(component.getType())) {
            result.put("success", false);
            result.put("message", GIT_COMPONENT_REQUIRED);
            return result;
        }
        GitRepoPathResolver.ResolveResult resolved = GitRepoPathResolver.resolve(component.getUrl(), repoPath);
        result.put("success", resolved.isSuccess());
        if (resolved.isSuccess()) {
            result.put("gitRepo", resolved.getGitRepo());
        } else {
            result.put("message", resolved.getErrorMessage());
        }
        return result;
    }

    /**
     * 删除服务
     */
    @RequiresPermission("service:manage")
    @DeleteMapping("/{id}")
    public boolean deleteService(@PathVariable Long id) {
        projectAccessService.assertCanOperateService(id);
        // 跑过任务的服务不能删：删掉后历史任务、重建、回滚都会悬空，不再使用的改为禁用
        deletionGuard.assertDeletable(ResourceReferenceChecker.SERVICE, id);
        return serviceMapper.deleteById(id) > 0;
    }

    private void applyServiceFields(Service service, ServiceDTO request, boolean isCreate) {
        String name = isCreate ? RequiredFields.requireText(request.getName(), "服务名称")
                : RequiredFields.optionalText(request.getName(), "服务名称");
        if (name != null) {
            service.setName(name);
        }
        if (isCreate) {
            service.setCode(resolveUniqueServiceCode(service.getName()));
        }

        if (isCreate && request.getComponentId() == null && !StringUtils.hasText(request.getGitRepo())) {
            // 页面上必须选 Git 组件；直接传完整仓库地址 gitRepo 的老接口用法仍然允许
            throw new BusinessException("请选择 Git 组件");
        }
        applyGitRepoFields(service, request);

        if (isCreate) {
            service.setGitType("branch");
        }
        if (request.getDefaultBranch() != null && !request.getDefaultBranch().trim().isEmpty()) {
            service.setDefaultBranch(request.getDefaultBranch().trim());
        } else if (isCreate) {
            // 与表字段默认值一致，写明后创建接口的返回值才不是 null
            service.setDefaultBranch("master");
        }
        // 没带表示用默认值（新建）或不改（修改）；显式传了空值拒绝
        String serviceType = RequiredFields.optionalText(request.getServiceType(), "服务类型");
        if (serviceType != null) {
            service.setServiceType(serviceType);
        } else if (isCreate) {
            service.setServiceType("backend");
        }

        if (request.getServicePort() != null) {
            validateServicePort(request.getServicePort());
            service.setServicePort(request.getServicePort());
        } else if (isCreate) {
            throw new BusinessException("请填写对外提供服务端口");
        }
        // 没带表示不改；空串表示清空（修改时由 updateService 显式写 NULL）
        if (request.getArtifactPath() != null) {
            try {
                service.setArtifactPath(ArtifactCollector.normalizeArtifactPath(request.getArtifactPath()));
            } catch (IllegalArgumentException e) {
                throw new BusinessException(e.getMessage());
            }
        }
    }

    private void validateServicePort(Integer port) {
        if (port == null || port < 1 || port > 65535) {
            throw new BusinessException("对外提供服务端口须为 1-65535 之间的整数");
        }
    }

    private void applyGitRepoFields(Service service, ServiceDTO request) {
        if (request.getComponentId() != null) {
            Component component = componentMapper.selectById(request.getComponentId());
            if (component == null) {
                throw new BusinessException("关联的 Git 组件不存在");
            }
            if (!GitRepoPathResolver.isGitComponentType(component.getType())) {
                throw new BusinessException(GIT_COMPONENT_REQUIRED);
            }
            String repoPath = request.getGitRepoPath();
            if (repoPath == null || repoPath.trim().isEmpty()) {
                throw new BusinessException("请填写仓库路径");
            }
            GitRepoPathResolver.ResolveResult resolved = GitRepoPathResolver.resolve(component.getUrl(), repoPath.trim());
            if (!resolved.isSuccess()) {
                throw new BusinessException(resolved.getErrorMessage());
            }
            GitRepoUrlPolicy.assertAllowed(resolved.getGitRepo());
            service.setComponentId(request.getComponentId());
            service.setGitRepoPath(repoPath.trim());
            service.setGitRepo(resolved.getGitRepo());
            return;
        }

        if (request.getGitRepo() != null) {
            String gitRepo = request.getGitRepo().trim();
            // 只接受 http(s)、ssh、git@host:path：- 开头会被 git 当成参数，file:// 和本地路径能读本机别的仓库
            if (!gitRepo.isEmpty()) {
                GitRepoUrlPolicy.assertAllowed(gitRepo);
            }
            service.setGitRepo(gitRepo);
            service.setComponentId(null);
            service.setGitRepoPath(request.getGitRepoPath());
        }
    }

    private ServiceDTO toDto(Service service) {
        Map<Long, String> projectNames = new HashMap<>();
        if (service.getProjectId() != null) {
            Project project = projectMapper.selectById(service.getProjectId());
            if (project != null) {
                projectNames.put(project.getId(), project.getName());
            }
        }
        return toDto(service, projectNames);
    }

    private ServiceDTO toDto(Service service, Map<Long, String> projectNames) {
        ServiceDTO dto = new ServiceDTO();
        BeanUtils.copyProperties(service, dto);
        if (service.getProjectId() != null && projectNames.containsKey(service.getProjectId())) {
            dto.setProjectName(projectNames.get(service.getProjectId()));
        }
        if (service.getComponentId() != null) {
            Component component = componentMapper.selectById(service.getComponentId());
            if (component != null) {
                dto.setComponentName(component.getName());
            }
        }
        if (service.getOwnerUserId() != null) {
            dto.setOwnerName(displayName(userMapper.selectById(service.getOwnerUserId())));
        }
        return dto;
    }

    private String displayName(User user) {
        return UserDisplayName.of(user);
    }

    private String resolveUniqueServiceCode(String name) {
        String base = generateServiceCode(name);
        String code = base;
        int suffix = 1;
        while (codeExists(code)) {
            suffix++;
            code = base + "-" + suffix;
        }
        return code;
    }

    private boolean codeExists(String code) {
        QueryWrapper<Service> wrapper = new QueryWrapper<>();
        wrapper.eq("code", code);
        return serviceMapper.selectCount(wrapper) > 0;
    }

    private String generateServiceCode(String name) {
        if (name == null || name.trim().isEmpty()) {
            return "service";
        }
        String slug = name.trim().toLowerCase()
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (!slug.isEmpty()) {
            return slug;
        }
        return "svc-" + Integer.toHexString(name.trim().hashCode()).replace("-", "");
    }
}
