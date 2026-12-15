package com.opsflow.api.dto;

import lombok.Data;

/**
 * 环境DTO
 */
@Data
public class EnvDTO {
    
    private Long id;
    
    private String name;

    private Long clusterId;
    
    private String k8sCluster;

    private String clusterServer;
    
    private String k8sNamespace;

    /** 镜像命名空间（Harbor 项目）；修改时不带表示不改，传空串表示清空（与 K8s 命名空间相同） */
    private String imageNamespace;

    /** 实际使用的镜像命名空间：镜像命名空间 → K8s 命名空间 → 环境名称 → default（只读） */
    private String effectiveImageNamespace;

    /** 保存后的提示：镜像仓库里还没有这个项目（只提示，不影响保存；只读） */
    private String imageNamespaceWarning;

    /**
     * 环境类型：prod / nonprod
     */
    private String envType;
    
    private Integer status;
}


