package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.integration.k8s.K8sCredentialService;
import com.opsflow.integration.pipeline.DeployTarget;
import com.opsflow.integration.pipeline.PipelineExecutionContext;

/** 部署类步骤在 kubectl 命令前设置 kubeconfig 的脚本 */
final class DeployKubeconfig {

    private DeployKubeconfig() {
    }

    /**
     * 直连时为空：kubeconfig 由执行方写到本机临时文件。集群设置了连接方式时只用这个集群自己的，取不到就报错。
     */
    static String setup(K8sCredentialService credentials, DeployTarget target, PipelineExecutionContext context) {
        if (target.isDirect()) {
            return "";
        }
        if (target.isClusterManaged()) {
            credentials.requireClusterKubeconfig(target.getClusterId(), target.getClusterName());
        }
        return credentials.buildRemoteKubeconfigSetup(context.getExecutionId(),
                context.getEnvironment() != null ? context.getEnvironment().getClusterId() : null, null);
    }
}
