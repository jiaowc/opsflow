package com.opsflow.service.impl;

import com.opsflow.api.dto.ClusterCheckItemDTO;
import com.opsflow.api.dto.ClusterCheckResultDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.exception.NotFoundException;
import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.dao.mapper.ClusterMapper;
import com.opsflow.dao.model.BuildNode;
import com.opsflow.dao.model.Cluster;
import com.opsflow.integration.k8s.K8sCredentialService;
import com.opsflow.integration.pipeline.DirectKubectlRunner;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.service.ClusterConnectivityService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

@Service
public class ClusterConnectivityServiceImpl implements ClusterConnectivityService {

    private static final int CHECK_TIMEOUT_MS = 45000;

    @Autowired
    private ClusterMapper clusterMapper;

    @Autowired
    private BuildNodeMapper buildNodeMapper;

    @Autowired
    private K8sCredentialService k8sCredentialService;

    @Autowired
    private NodeCommandHelper nodeCommandHelper;

    @Autowired
    private DirectKubectlRunner directKubectlRunner;

    @Override
    public ClusterCheckResultDTO check(Long clusterId, Long proxyNodeId) {
        Cluster cluster = clusterMapper.selectById(clusterId);
        if (cluster == null) {
            throw new NotFoundException("集群不存在");
        }

        ClusterCheckResultDTO result = new ClusterCheckResultDTO();
        result.setClusterId(cluster.getId());
        result.setClusterName(cluster.getName());
        result.setItems(new ArrayList<ClusterCheckItemDTO>());

        BuildNode proxyNode = null;
        if (proxyNodeId != null) {
            proxyNode = buildNodeMapper.selectById(proxyNodeId);
            if (proxyNode == null) {
                throw new BusinessException("代理节点不存在");
            }
            result.setProxyNodeId(proxyNode.getId());
            result.setProxyNodeName(describeNode(proxyNode));
        } else {
            result.setProxyNodeId(null);
            result.setProxyNodeName("本机");
        }

        List<ClusterCheckItemDTO> items = result.getItems();

        // 本机执行，或集群设置了连接方式时，部署只用集群自己的 kubeconfig，检测也按同样的来
        String kubeconfig = proxyNodeId == null || cluster.getConnectMode() != null
                ? k8sCredentialService.resolveFromCluster(clusterId)
                : k8sCredentialService.resolveKubeconfigContent(clusterId, null);
        ClusterCheckItemDTO kubeItem = new ClusterCheckItemDTO();
        kubeItem.setKey("kubeconfig");
        kubeItem.setName("Kubeconfig 配置");
        kubeItem.setRequired(true);
        if (kubeconfig == null || kubeconfig.trim().isEmpty()) {
            kubeItem.setPassed(false);
            kubeItem.setMessage("集群未关联有效的 Kubeconfig 凭据");
            items.add(kubeItem);
            result.setPassed(false);
            result.setSummary("请先在集群中关联 Kubeconfig 凭据");
            return result;
        }
        kubeItem.setPassed(true);
        kubeItem.setDetail("已加载");
        kubeItem.setMessage("使用集群关联的凭据");
        items.add(kubeItem);

        String sessionKey = "cluster-check-" + clusterId + "-" + System.currentTimeMillis();
        String kubeSetup = proxyNodeId != null
                ? k8sCredentialService.buildRemoteKubeconfigSetup(sessionKey, clusterId, null) : null;
        Function<String, NodeCommandHelper.CommandResult> onlyKubectl = script -> proxyNodeId != null
                ? nodeCommandHelper.runOnNode(proxyNodeId, kubeSetup + script, CHECK_TIMEOUT_MS)
                : directKubectlRunner.runWithoutProbe(kubeconfig, cluster.getName(), script, CHECK_TIMEOUT_MS);
        Function<String, NodeCommandHelper.CommandResult> onCluster = script -> proxyNodeId != null
                ? onlyKubectl.apply(script)
                : directKubectlRunner.run(kubeconfig, cluster.getName(), script, CHECK_TIMEOUT_MS);

        items.add(runCheck(onlyKubectl, "kubectl_client", "kubectl 客户端", true,
                "kubectl version --client 2>&1 | head -n 3"));

        items.add(runCheck(onCluster, "cluster_info", "集群连通 (cluster-info)", true,
                "kubectl cluster-info --request-timeout=15s 2>&1 | head -n 8"));

        items.add(runCheck(onCluster, "api_ready", "API Ready", false,
                "kubectl get --raw=/readyz --request-timeout=10s 2>&1"));

        boolean passed = items.stream()
                .filter(item -> Boolean.TRUE.equals(item.getRequired()))
                .allMatch(item -> Boolean.TRUE.equals(item.getPassed()));
        result.setPassed(passed);
        String location = "（执行位置: " + (proxyNodeId == null ? "OpsFlow 本机" : result.getProxyNodeName()) + "）";
        result.setSummary(passed
                ? "集群连通检测通过" + location
                : "集群连通检测未通过" + location + "，请检查 kubeconfig 与网络"
                    + (proxyNodeId == null ? "；OpsFlow 不能直接访问该集群时，可把连接方式改为「通过代理节点」" : ""));
        return result;
    }

    private ClusterCheckItemDTO runCheck(Function<String, NodeCommandHelper.CommandResult> runner,
                                         String key, String name, boolean required, String command) {
        ClusterCheckItemDTO item = new ClusterCheckItemDTO();
        item.setKey(key);
        item.setName(name);
        item.setRequired(required);
        try {
            NodeCommandHelper.CommandResult cmd = runner.apply(command);
            String output = cmd.getOutput() != null ? cmd.getOutput().trim() : "";
            if (output.length() > 500) {
                output = output.substring(0, 500) + "...";
            }
            item.setPassed(cmd.isSuccess());
            item.setDetail(output.isEmpty() ? "-" : output);
            if (cmd.isSuccess()) {
                item.setMessage("通过");
            } else {
                item.setMessage(cmd.getErrorMessage() != null ? cmd.getErrorMessage() : "命令执行失败");
            }
        } catch (Exception e) {
            item.setPassed(false);
            item.setDetail("-");
            item.setMessage(e.getMessage() != null ? e.getMessage() : "检测异常");
        }
        return item;
    }

    private String describeNode(BuildNode node) {
        String name = node.getName() != null && !node.getName().trim().isEmpty()
                ? node.getName().trim()
                : "node-" + node.getId();
        String host = node.getHost() != null && !node.getHost().trim().isEmpty()
                ? node.getHost().trim()
                : "";
        return host.isEmpty() ? name : name + " (" + host + ")";
    }
}
