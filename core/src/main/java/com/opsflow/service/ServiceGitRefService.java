package com.opsflow.service;

import com.opsflow.api.dto.GitRefBatchRequest;

import java.util.List;
import java.util.Map;

/**
 * 查询 Git 仓库分支 / Tag
 */
public interface ServiceGitRefService {

    /** 按服务查询：校验当前用户能查看该服务所属项目，仓库地址和 Git 组件取自服务 */
    List<String> listRefsForService(Long serviceId, String refType);

    /**
     * 按仓库地址查询（新建、编辑服务时预览）：必须指定 Git 组件，且仓库地址与组件地址一致，
     * 否则拒绝，组件凭据不会发给组件以外的主机。调用方负责校验「服务管理」权限。
     */
    List<String> listRefsForRepo(String gitRepo, String refType, Long componentId);

    /** 批量按服务查询；看不到的服务、不存在的服务不返回。返回值的键为 {@code serviceId|branch} 或 {@code serviceId|tag} */
    Map<String, List<String>> listRefsBatch(List<GitRefBatchRequest.GitRefQuery> queries);
}
