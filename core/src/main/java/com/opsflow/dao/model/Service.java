package com.opsflow.dao.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * 服务实体
 */
@Data
@TableName("service")
public class Service {
    
    @TableId(type = IdType.AUTO)
    private Long id;
    
    private String name;

    /** 所属项目 */
    private Long projectId;

    private String code;
    
    private String gitRepo;

    /**
     * 关联 Git 组件（GitLab、GitHub、通用 Git）
     */
    private Long componentId;

    /**
     * 仓库路径（相对组件地址或完整 URL）
     */
    private String gitRepoPath;

    /**
     * Git 类型：branch-分支 tag-标签
     */
    private String gitType;
    
    private String defaultBranch;

    /**
     * 服务类型：backend-后端 frontend-前端 lib-库
     */
    private String serviceType;

    /**
     * 对外提供服务端口
     */
    private Integer servicePort;
    
    private String k8sDeployment;
    
    private String k8sNamespace;
    
    private String dockerfilePath;
    
    private String buildCommand;

    /**
     * 构建产物：多模块仓库里本服务的模块目录（如 ruoyi-auth）或 jar 路径（可含 *），
     * 内置「后端构建」按它选 jar；为空时自动选择，规则见 ArtifactCollector
     */
    private String artifactPath;
    
    private Long ownerUserId;
    
    private Integer status;
    
    private LocalDateTime createTime;
    
    private LocalDateTime updateTime;
}

