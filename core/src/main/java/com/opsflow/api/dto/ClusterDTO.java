package com.opsflow.api.dto;

import lombok.AccessLevel;
import lombok.Data;
import lombok.Getter;
import lombok.Setter;

/**
 * 集群 DTO
 */
@Data
public class ClusterDTO {

    private Long id;

    private String name;

    private String server;

    private Integer status;

    private String description;

    /**
     * 关联钥匙串 ID
     */
    private Long credentialId;

    /**
     * 关联钥匙串名称（展示用）
     */
    private String credentialName;

    /**
     * 连接方式：direct 直连，proxy 通过代理节点，null 未设置（沿用流水线部署节点）。
     * 新建时不带或为 null 按 direct 保存；修改时不带这个字段表示不改，传 null 表示改回未设置。
     */
    private String connectMode;

    /** 代理节点 ID，connectMode 为 proxy 时必填，其他方式忽略 */
    private Long proxyNodeId;

    /** 代理节点名称（只读）；节点已不存在时为 null */
    private String proxyNodeName;

    /** 请求里是否带了 connectMode（含显式 null），用来区分「不改」和「改回未设置」；不是接口字段 */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private boolean connectModeProvided;

    public void setConnectMode(String connectMode) {
        this.connectMode = connectMode;
        this.connectModeProvided = true;
    }

    /** 请求里是否带了 connectMode 字段 */
    public boolean connectModeProvided() {
        return connectModeProvided;
    }
}
