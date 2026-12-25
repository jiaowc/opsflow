package com.opsflow.service.impl;

import com.opsflow.api.dto.ClusterCheckResultDTO;
import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.dao.mapper.ClusterMapper;
import com.opsflow.dao.model.BuildNode;
import com.opsflow.dao.model.Cluster;
import com.opsflow.integration.k8s.K8sCredentialService;
import com.opsflow.integration.pipeline.DirectKubectlRunner;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.support.FakeKubectl;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 集群检测选「OpsFlow 本机」时，和直连部署用同样的执行方式 */
class ClusterConnectivityLocalCheckTest {

    @TempDir
    Path dir;

    private ClusterConnectivityServiceImpl service;
    private K8sCredentialService credentials;
    private FakeKubectl kubectl;

    @BeforeEach
    void setUp() throws Exception {
        service = MockInjector.inject(new ClusterConnectivityServiceImpl());
        credentials = MockInjector.field(service, "k8sCredentialService");
        Cluster cluster = new Cluster();
        cluster.setId(7L);
        cluster.setName("local-k8s");
        when(MockInjector.<ClusterMapper>field(service, "clusterMapper").selectById(7L)).thenReturn(cluster);
        when(credentials.resolveFromCluster(7L)).thenReturn(FakeKubectl.KUBECONFIG);
        // 别的 K8s 组件的 kubeconfig，本机检测不能用它
        when(credentials.resolveKubeconfigContent(any(), any())).thenReturn("other-component");
        DirectKubectlRunner runner = new DirectKubectlRunner();
        kubectl = new FakeKubectl(dir);
        kubectl.install(runner);
        ReflectionTestUtils.setField(service, "directKubectlRunner", runner);
    }

    @Test
    void localCheckUsesTheClusterKubeconfigWithoutPlatformEnvironment() throws Exception {
        ClusterCheckResultDTO result = service.check(7L, null);

        assertTrue(result.getPassed(), String.valueOf(result.getItems()));
        assertEquals("本机", result.getProxyNodeName());
        assertEquals("集群连通检测通过（执行位置: OpsFlow 本机）", result.getSummary());
        assertEquals(FakeKubectl.KUBECONFIG, kubectl.read("kubeconfig"));
        assertFalse(kubectl.read("env").contains("db-secret"));
        verifyNoInteractions(MockInjector.<NodeCommandHelper>field(service, "nodeCommandHelper"));
    }

    @Test
    void unreachableClusterFailsAndSuggestsProxyNode() throws Exception {
        kubectl.script("case \"$*\" in version*) exit 0;; esac\n"
                + "echo 'The connection to the server 127.0.0.1:6443 was refused - did you specify the right host or port?'; exit 1");

        ClusterCheckResultDTO result = service.check(7L, null);

        assertFalse(result.getPassed());
        assertTrue(result.getSummary().startsWith("集群连通检测未通过（执行位置: OpsFlow 本机）"), result.getSummary());
        assertTrue(result.getSummary().contains("通过代理节点"), result.getSummary());
        assertTrue(String.valueOf(result.getItems()).contains("连不上集群「local-k8s」"), String.valueOf(result.getItems()));
    }

    /** 走代理节点时命令在节点上执行，文件路径也是节点上的，保持可用 */
    @Test
    void checkOnNodeNamesTheNodeAndStillAcceptsFilePaths() {
        BuildNode node = new BuildNode();
        node.setId(9L);
        node.setName("proxy-1");
        when(MockInjector.<BuildNodeMapper>field(service, "buildNodeMapper").selectById(9L)).thenReturn(node);
        when(credentials.resolveKubeconfigContent(any(), any()))
                .thenReturn("users:\n- name: u\n  user: {tokenFile: /var/run/token}\n");
        when(credentials.buildRemoteKubeconfigSetup(any(), any(), any())).thenReturn("setup\n");
        NodeCommandHelper.CommandResult command = new NodeCommandHelper.CommandResult();
        command.setSuccess(true);
        command.setOutput("ok");
        NodeCommandHelper nodes = MockInjector.field(service, "nodeCommandHelper");
        when(nodes.runOnNode(eq(9L), anyString(), anyInt())).thenReturn(command);

        String passed = service.check(7L, 9L).getSummary();
        command.setSuccess(false);
        String failed = service.check(7L, 9L).getSummary();

        assertTrue(passed.startsWith("集群连通检测通过（执行位置: proxy-1"), passed);
        assertTrue(failed.startsWith("集群连通检测未通过（执行位置: proxy-1"), failed);
    }

    @Test
    void clusterWithoutCredentialIsNotCheckedWithAnotherKubeconfig() throws Exception {
        when(credentials.resolveFromCluster(7L)).thenReturn(null);

        assertFalse(service.check(7L, null).getPassed());
        assertEquals("", kubectl.read("calls"));
    }
}
