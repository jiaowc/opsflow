package com.opsflow.integration.pipeline;

/**
 * 流水线步骤在哪类节点上执行：构建节点（流水线模版的 buildNodeIds）或部署节点（deployNodeId）。
 */
public enum PipelineNodeKind {
    BUILD("构建"),
    DEPLOY("部署");

    private final String label;

    PipelineNodeKind(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
