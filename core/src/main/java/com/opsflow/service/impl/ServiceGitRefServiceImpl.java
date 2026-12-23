package com.opsflow.service.impl;

import com.opsflow.api.dto.GitRefBatchRequest;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.exception.NotFoundException;
import com.opsflow.integration.git.GitCredentialService;
import com.opsflow.integration.git.GitRefService;
import com.opsflow.service.BuildService;
import com.opsflow.service.ProjectAccessService;
import com.opsflow.service.ServiceGitRefService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ServiceGitRefServiceImpl implements ServiceGitRefService {

    @Autowired
    private GitRefService gitRefService;

    @Autowired
    private GitCredentialService gitCredentialService;

    @Autowired
    private BuildService buildService;

    @Autowired
    private ProjectAccessService projectAccessService;

    @Override
    public List<String> listRefsForService(Long serviceId, String refType) {
        if (serviceId == null) {
            throw new BusinessException("请传 serviceId");
        }
        // 与页面选分支用的 /api/build/service/{id}/branches 同一实现：先校验项目可见，再取服务的仓库和组件
        return buildService.getBranches(serviceId, refType);
    }

    @Override
    public List<String> listRefsForRepo(String gitRepo, String refType, Long componentId) {
        if (!StringUtils.hasText(gitRepo)) {
            throw new BusinessException("仓库地址不能为空");
        }
        if (componentId == null) {
            throw new BusinessException("按仓库地址查询分支时必须指定 Git 组件（componentId），或改传 serviceId");
        }
        String repo = gitRepo.trim();
        if (gitCredentialService.resolveComponentForRepo(repo, componentId) == null) {
            throw new BusinessException("仓库地址与 Git 组件地址不一致，或组件不存在、已禁用、不是 Git 类组件（GitLab、GitHub、通用 Git）");
        }
        return gitRefService.listRefs(repo, refType, componentId);
    }

    @Override
    public Map<String, List<String>> listRefsBatch(List<GitRefBatchRequest.GitRefQuery> queries) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        if (queries == null) {
            return result;
        }
        Map<String, GitRefBatchRequest.GitRefQuery> uniqueQueries = new LinkedHashMap<>();
        for (GitRefBatchRequest.GitRefQuery query : queries) {
            if (query == null) {
                continue;
            }
            if (query.getServiceId() == null) {
                throw new BusinessException("批量查询分支请为每一项传 serviceId，不再支持只传仓库地址");
            }
            uniqueQueries.put(buildKey(query.getServiceId(), query.getType()), query);
        }
        for (Map.Entry<String, GitRefBatchRequest.GitRefQuery> entry : uniqueQueries.entrySet()) {
            GitRefBatchRequest.GitRefQuery query = entry.getValue();
            if (!projectAccessService.canViewService(query.getServiceId())) {
                continue;
            }
            try {
                result.put(entry.getKey(), buildService.getBranches(query.getServiceId(), normalizeType(query.getType())));
            } catch (NotFoundException e) {
                // 服务已删除：和看不到的服务一样不返回，不让整批失败
            }
        }
        return result;
    }

    private static String buildKey(Long serviceId, String type) {
        return serviceId + "|" + normalizeType(type);
    }

    private static String normalizeType(String type) {
        return "tag".equalsIgnoreCase(type == null ? null : type.trim()) ? "tag" : "branch";
    }
}
