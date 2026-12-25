package com.opsflow.dao.model;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 集群实体
 */
@Data
@TableName("cluster")
public class Cluster {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    private String server;

    private Integer status;

    private String description;

    /**
     * 关联钥匙串 ID（kubeconfig）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long credentialId;

    /**
     * 连接方式：direct 直连，proxy 通过代理节点，空表示未设置（沿用流水线部署节点）。
     * 改回未设置要写成 NULL，所以不跳过 null
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String connectMode;

    /** 代理节点 ID，仅 connectMode=proxy 时有值；清空要写成 NULL */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long proxyNodeId;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
