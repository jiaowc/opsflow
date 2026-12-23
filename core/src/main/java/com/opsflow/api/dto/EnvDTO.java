package com.opsflow.api.dto;

import lombok.AccessLevel;
import lombok.Data;
import lombok.Getter;
import lombok.Setter;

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
     * 默认副本数（模版变量 ${replicas}），为空视为 1，范围 0 ~ 100。
     * 修改时不带这个字段表示不改，传 null 表示清空。
     */
    private Integer defaultReplicas;

    /** 请求里是否带了 defaultReplicas（含显式 null），用来区分「不改」和「清空」；不是接口字段 */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private boolean defaultReplicasProvided;

    public void setDefaultReplicas(Integer defaultReplicas) {
        this.defaultReplicas = defaultReplicas;
        this.defaultReplicasProvided = true;
    }

    /** 请求里是否带了 defaultReplicas 字段 */
    public boolean defaultReplicasProvided() {
        return defaultReplicasProvided;
    }

    /**
     * 拉镜像 Secret 名（模版变量 ${imagePullSecret}），K8s 资源名规则，最长 253；为空表示用 harbor-registry-secret。
     * 修改时不带这个字段表示不改，传 null 或空串表示清空。
     */
    private String imagePullSecret;

    /** 实际使用的拉镜像 Secret 名：imagePullSecret → harbor-registry-secret（只读） */
    private String effectiveImagePullSecret;

    /** 请求里是否带了 imagePullSecret（含显式 null）；不是接口字段 */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private boolean imagePullSecretProvided;

    public void setImagePullSecret(String imagePullSecret) {
        this.imagePullSecret = imagePullSecret;
        this.imagePullSecretProvided = true;
    }

    /** 请求里是否带了 imagePullSecret 字段 */
    public boolean imagePullSecretProvided() {
        return imagePullSecretProvided;
    }

    /**
     * 环境类型：prod / nonprod
     */
    private String envType;
    
    private Integer status;
}


