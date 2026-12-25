package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.dao.model.BuildNode;
import com.opsflow.dao.model.Cluster;
import com.opsflow.integration.k8s.K8sClient;
import com.opsflow.integration.k8s.K8sCredentialService;
import com.opsflow.integration.pipeline.DeployTarget;
import com.opsflow.integration.pipeline.DirectKubectlRunner;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.PipelineNodeKind;
import com.opsflow.integration.pipeline.step.StepExecutionResult;
import com.opsflow.integration.pipeline.step.StepExecutor;
import com.opsflow.integration.ssh.SshClient;
import com.opsflow.integration.ssh.SshCommandResult;
import com.opsflow.support.FakeKubectl;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Map;

import static com.opsflow.integration.pipeline.step.impl.StepTestSupport.params;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 部署、检查状态、回滚在三种连接方式下的执行位置和 kubeconfig */
class DirectClusterStepsTest {

    private static final String MANIFEST = "apiVersion: apps/v1\nkind: Deployment\nmetadata:\n  name: ruoyi-vue\nspec:\n"
            + "  template:\n    spec:\n      imagePullSecrets:\n        - name: regcred\n";

    @TempDir
    Path dir;

    private FakeKubectl kubectl;
    private NodeCommandHelper helper;
    private K8sCredentialService credentials;
    private K8sClient k8sClient;
    private SshClient sshClient;
    private PipelineExecutionContext context;

    @BeforeEach
    void setUp() throws Exception {
        kubectl = new FakeKubectl(Files.createDirectory(dir.resolve("bin")));
        k8sClient = mock(K8sClient.class);
        credentials = mock(K8sCredentialService.class);
        when(credentials.requireClusterKubeconfig(7L, "local-k8s")).thenReturn(FakeKubectl.KUBECONFIG);
        when(credentials.buildRemoteKubeconfigSetup(any(), any(), any())).thenReturn("# remote-kubeconfig\n");
        DirectKubectlRunner runner = new DirectKubectlRunner();
        ReflectionTestUtils.setField(runner, "k8sCredentialService", credentials);
        kubectl.install(runner);
        helper = MockInjector.inject(new NodeCommandHelper());
        ReflectionTestUtils.setField(helper, "directKubectlRunner", runner);
        sshClient = MockInjector.field(helper, "sshClient");
        context = StepTestSupport.context();
        context.setStepTimeoutSeconds(60);
    }

    private void connect(String mode, Long proxyNodeId, Long pipelineNodeId) {
        Cluster cluster = new Cluster();
        cluster.setId(7L);
        cluster.setName("local-k8s");
        cluster.setConnectMode(mode);
        cluster.setProxyNodeId(proxyNodeId);
        PipelineExecutionContext.ExecutionOptions options = new PipelineExecutionContext.ExecutionOptions();
        options.setDeployNodeId(pipelineNodeId);
        options.setDeployTarget(DeployTarget.of(cluster, pipelineNodeId));
        context.setOptions(options);
    }

    private <T extends StepExecutor> T step(T executor) {
        ReflectionTestUtils.setField(executor, "k8sClient", k8sClient);
        ReflectionTestUtils.setField(executor, "nodeCommandHelper", helper);
        ReflectionTestUtils.setField(executor, "k8sCredentialService", credentials);
        return executor;
    }

    private StepExecutionResult deploy(String... extra) throws Exception {
        Path manifest = dir.resolve("deployment.yaml");
        Files.write(manifest, MANIFEST.getBytes(StandardCharsets.UTF_8));
        Map<String, String> params = params(extra);
        params.put("imageFullName", "harbor.local/dev/ruoyi-vue:1");
        params.put("renderedManifests", manifest.toString());
        return step(new DeployStepExecutor()).execute("deploy", params, context);
    }

    @Test
    void directDeployRunsTheSameKubectlCommandsWithTheClusterKubeconfig() throws Exception {
        connect("direct", null, 5L);

        StepExecutionResult result = deploy();

        assertTrue(result.getSuccess(), result.getErrorMessage());
        String calls = kubectl.read("calls");
        assertTrue(calls.contains("get secret regcred"), calls);
        assertTrue(calls.contains("apply -f -"), calls);
        assertTrue(calls.contains("set image deployment/ruoyi-vue"), calls);
        assertTrue(kubectl.read("applied").contains("name: ruoyi-vue"));
        assertEquals(FakeKubectl.KUBECONFIG, kubectl.read("kubeconfig"));
        assertTrue(result.getLog().contains("执行节点: 直连 local-k8s"), result.getLog());
        verifyNoInteractions(k8sClient, sshClient);
    }

    @Test
    void directCheckAndRollbackDoNotUseTheBuiltInClient() throws Exception {
        connect("direct", null, null);

        assertTrue(step(new CheckDeployStepExecutor()).execute("check_deploy", params(), context).getSuccess());
        assertTrue(step(new RollbackStepExecutor()).execute("rollback", params(), context).getSuccess());

        String calls = kubectl.read("calls");
        assertTrue(calls.contains("rollout status deployment/ruoyi-vue"), calls);
        assertTrue(calls.contains("rollout undo deployment/ruoyi-vue"), calls);
        verifyNoInteractions(k8sClient, sshClient);
    }

    @Test
    void directDeployRefusesDeployScriptBeforeApply() throws Exception {
        connect("direct", null, 5L);

        StepExecutionResult result = deploy("deployScript", "echo hi");

        assertFalse(result.getSuccess());
        assertTrue(result.getErrorMessage().contains("额外部署脚本"), result.getErrorMessage());
        assertTrue(result.getErrorMessage().contains("通过代理节点"), result.getErrorMessage());
        assertEquals("", kubectl.read("calls"));
    }

    @Test
    void unreachableClusterIsExplainedInAllThreeStepsWithoutSwitchingNode() throws Exception {
        connect("direct", null, 5L);
        kubectl.script("echo 'Unable to connect to the server: dial tcp 10.0.0.1:6443: i/o timeout'; exit 1");

        String[] errors = {
                deploy().getErrorMessage(),
                step(new CheckDeployStepExecutor()).execute("check_deploy", params(), context).getErrorMessage(),
                step(new RollbackStepExecutor()).execute("rollback", params(), context).getErrorMessage()};

        for (String error : errors) {
            assertTrue(error.contains("连不上集群「local-k8s」"), error);
            assertTrue(error.contains("通过代理节点"), error);
        }
        verifyNoInteractions(k8sClient, sshClient);
    }

    @Test
    void proxyClusterRunsOnItsOwnNodeInsteadOfThePipelineNode() throws Exception {
        connect("proxy", 9L, 5L);
        BuildNodeMapper nodes = MockInjector.field(helper, "buildNodeMapper");
        BuildNode proxy = new BuildNode();
        proxy.setId(9L);
        proxy.setName("proxy-node");
        when(nodes.selectById(9L)).thenReturn(proxy);
        SshCommandResult ok = new SshCommandResult();
        ok.setSuccess(true);
        ok.setOutput("");
        when(sshClient.execute(eq(proxy), anyString(), anyInt(), any(), anyInt(), anyInt())).thenReturn(ok);

        StepExecutionResult result = deploy("deployScript", "echo hi");

        assertTrue(result.getSuccess(), result.getErrorMessage());
        verify(sshClient).execute(eq(proxy), contains("apply -f -"), anyInt(), any(), anyInt(), anyInt());
        assertTrue(result.getLog().contains("proxy-node"), result.getLog());
        assertEquals("", kubectl.read("calls"));
    }

    @Test
    void buildStepsNeverRunLocallyBecauseTheClusterIsDirect() {
        connect("direct", null, null);

        NodeCommandHelper.CommandResult result = helper.runOnBuildNode(context, "echo RAN_ON_PLATFORM");

        assertFalse(result.isSuccess());
        assertTrue(result.getErrorMessage().contains("没有选择构建节点"), result.getErrorMessage());
        assertNotNull(helper.missingNodeMessage(context, EnumSet.of(PipelineNodeKind.BUILD)));
        assertNull(helper.missingNodeMessage(context, EnumSet.of(PipelineNodeKind.DEPLOY)));
    }

    @Test
    void unsetClusterWithoutPipelineNodePointsToClusterManagement() {
        connect(null, null, null);

        String message = helper.missingNodeMessage(context, EnumSet.of(PipelineNodeKind.DEPLOY));

        assertTrue(message.contains("集群「local-k8s」"), message);
        assertTrue(message.contains("集群管理"), message);
        // 老开关仍然有效：没设置连接方式的集群照旧走平台内置客户端
        helper.setAllowLocalExecution(true);
        assertNull(helper.missingNodeMessage(context, EnumSet.of(PipelineNodeKind.DEPLOY)));
        // 设成代理节点却没选节点时，老开关不能让它改在本机执行
        connect("proxy", null, 5L);
        assertNotNull(helper.missingNodeMessage(context, EnumSet.of(PipelineNodeKind.DEPLOY)));
    }

    @Test
    void stepSpecificNodeWinsOverDirect() {
        connect("direct", null, 5L);
        context.getOptions().setNodeId(3L);

        assertEquals(3L, helper.resolveDeployTarget(context).getNodeId());
    }
}
