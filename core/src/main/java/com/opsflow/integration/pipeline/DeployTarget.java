package com.opsflow.integration.pipeline;

import com.opsflow.dao.model.Cluster;

/**
 * 部署类命令（kubectl）在哪里执行。取值规则只写在这里：
 * 步骤指定的节点 → 集群的连接方式（直连 / 代理节点）→ 未设置连接方式的集群用流水线模版的部署节点。
 */
public final class DeployTarget {

    public static final String MODE_DIRECT = "direct";
    public static final String MODE_PROXY = "proxy";

    public enum Kind {
        /** OpsFlow 本机，用目标集群自己的 kubeconfig */
        DIRECT,
        /** 某台节点 */
        NODE,
        /** 没有配置在哪里执行 */
        NONE
    }

    private final Kind kind;
    private final Long nodeId;
    private final Long clusterId;
    private final String clusterName;
    private final boolean clusterManaged;

    private DeployTarget(Kind kind, Long nodeId, Long clusterId, String clusterName, boolean clusterManaged) {
        this.kind = kind;
        this.nodeId = nodeId;
        this.clusterId = clusterId;
        this.clusterName = clusterName;
        this.clusterManaged = clusterManaged;
    }

    /**
     * @param cluster              实际部署到的集群；环境没关联集群时为空
     * @param pipelineDeployNodeId 流水线模版的部署节点，只对没设置连接方式的集群有效
     */
    public static DeployTarget of(Cluster cluster, Long pipelineDeployNodeId) {
        Long clusterId = cluster != null ? cluster.getId() : null;
        String clusterName = cluster != null ? cluster.getName() : null;
        String mode = cluster != null ? cluster.getConnectMode() : null;
        if (MODE_DIRECT.equals(mode)) {
            return new DeployTarget(Kind.DIRECT, null, clusterId, clusterName, true);
        }
        boolean proxy = MODE_PROXY.equals(mode);
        Long nodeId = proxy ? cluster.getProxyNodeId() : pipelineDeployNodeId;
        return new DeployTarget(nodeId != null ? Kind.NODE : Kind.NONE, nodeId, clusterId, clusterName, proxy);
    }

    /** 步骤单独指定了节点时以它为准；没指定（null）时不变 */
    public DeployTarget withStepNode(Long stepNodeId) {
        return stepNodeId == null ? this
                : new DeployTarget(Kind.NODE, stepNodeId, clusterId, clusterName, clusterManaged);
    }

    public Kind getKind() {
        return kind;
    }

    public boolean isDirect() {
        return kind == Kind.DIRECT;
    }

    /** 没有配置在哪里执行 */
    public boolean isNone() {
        return kind == Kind.NONE;
    }

    /** 执行节点，仅 {@link Kind#NODE} 时有值 */
    public Long getNodeId() {
        return nodeId;
    }

    public Long getClusterId() {
        return clusterId;
    }

    public String getClusterName() {
        return clusterName;
    }

    /** 集群设置了连接方式：必须用这个集群自己的 kubeconfig，也不受 allow-local-execution 影响 */
    public boolean isClusterManaged() {
        return clusterManaged;
    }

    /** 日志和列表里的显示文字，仅直连时使用 */
    public String describeDirect() {
        return "直连 " + (clusterName != null ? clusterName : "集群 " + clusterId);
    }
}
