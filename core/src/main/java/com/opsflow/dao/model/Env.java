package com.opsflow.dao.model;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * 环境实体
 */
@Data
@TableName("env")
public class Env {
    public static final String TYPE_PROD = "prod";
    public static final String TYPE_NON_PROD = "nonprod";
    
    @TableId(type = IdType.AUTO)
    private Long id;
    
    private String name;

    /**
     * 关联集群；编辑环境时清空要写成 NULL（默认策略会跳过 null，集群就解不开）。
     * PUT /api/env/{id} 不带 clusterId 也视为清空，与流水线模版的节点字段一致。
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long clusterId;

    private String k8sNamespace;

    /**
     * 镜像命名空间（Harbor 项目），镜像地址为 仓库/镜像命名空间/服务标识:tag；为空时用 K8s 命名空间。
     * 编辑时清空要写成 NULL，所以和 clusterId 一样不跳过 null；PUT 不带这个字段时由 EnvController 保留原值
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String imageNamespace;

    /**
     * 默认副本数（模版变量 ${replicas}），为空视为 1；流水线任务没设置副本数时用它。
     * 编辑时清空要写成 NULL，所以不跳过 null；PUT 不带这个字段时由 EnvController 保留原值
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer defaultReplicas;

    /**
     * 拉镜像 Secret 名（模版变量 ${imagePullSecret}），为空用 harbor-registry-secret。只是名字，Secret 由使用者自己在命名空间里创建。
     * 编辑时清空要写成 NULL，所以不跳过 null；PUT 不带这个字段时由 EnvController 保留原值
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String imagePullSecret;

    /**
     * 环境类型：prod / nonprod
     */
    private String envType;
    
    private Integer status;
    
    private LocalDateTime createTime;
    
    private LocalDateTime updateTime;

    public boolean isProdEnv() {
        if (envType != null && !envType.trim().isEmpty()) {
            return TYPE_PROD.equalsIgnoreCase(envType.trim());
        }
        return "prod".equalsIgnoreCase(name);
    }
}

