package com.opsflow.service.impl.pipeline;

import com.opsflow.api.dto.PipelineJobViewDTO;
import com.opsflow.common.constant.BuildStatus;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.dao.mapper.ClusterMapper;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.mapper.ServiceMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.BuildNode;
import com.opsflow.dao.model.Cluster;
import com.opsflow.dao.model.Env;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.dao.model.Service;
import com.opsflow.integration.k8s.K8sCredentialService;
import com.opsflow.integration.pipeline.DirectKubectlRunner;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.step.impl.DeployStepExecutor;
import com.opsflow.service.PipelineRunService;
import com.opsflow.service.PipelineStepResolveService;
import com.opsflow.service.impl.WorkloadInstanceServiceImpl;
import com.opsflow.support.MockInjector;
import com.opsflow.support.MybatisTableInfo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 同一个任务在哪里执行 kubectl：执行、实例查看、列表显示、运行前检查四处的结果要一致。
 * 环境关联集群 7；上线任务可以用 buildParameters.clusterId 指定集群 8。流水线模版的部署节点是 5。
 */
class DeployTargetConsistencyTest {

    private static final String DEPLOY_STEP = "[{\"stepType\":\"deploy\",\"order\":1}]";
    private static final String ON_CLUSTER_8 = "{\"clusterId\":8}";

    private final Cluster cluster7 = cluster(7L, "local-k8s");
    private final Cluster cluster8 = cluster(8L, "remote-k8s");
    private Env env;
    private Pipeline pipeline;
    private BuildJob job;

    private PipelineJobRunner runner;
    private PipelineJobQueryService query;
    private PipelineNodePreflight preflight;
    private WorkloadInstanceServiceImpl instances;
    private NodeCommandHelper instanceNodes;
    private DirectKubectlRunner instanceDirect;
    private K8sCredentialService instanceCredentials;

    @BeforeEach
    void setUp() {
        MybatisTableInfo.init(BuildJob.class);
        env = new Env();
        env.setId(3L);
        env.setName("dev");
        env.setK8sNamespace("dev");
        env.setClusterId(7L);
        pipeline = new Pipeline();
        pipeline.setId(5L);
        pipeline.setName("cd");
        pipeline.setBuildNodeIds("2");
        pipeline.setDeployNodeId(5L);
        pipeline.setStepsConfig(DEPLOY_STEP);
        job = new BuildJob();
        job.setId(11L);
        job.setServiceId(1L);
        job.setEnvId(3L);
        job.setPipelineTemplateId(5L);
        job.setStatus(BuildStatus.SUCCESS);
        Service service = new Service();
        service.setId(1L);
        service.setCode("api");

        PipelineJobSupport support = MockInjector.inject(new PipelineJobSupport());
        PipelineStepResolveService steps = mock(PipelineStepResolveService.class);
        when(steps.resolveSteps(any())).thenAnswer(inv -> inv.getArgument(0));
        DeployTargetResolver resolver = wire(new DeployTargetResolver(), null, support, steps);
        ClusterMapper clusters = MockInjector.field(resolver, "clusterMapper");
        when(clusters.selectById(7L)).thenReturn(cluster7);
        when(clusters.selectById(8L)).thenReturn(cluster8);

        runner = wire(new PipelineJobRunner(), resolver, support, steps);
        query = wire(new PipelineJobQueryService(), resolver, support, steps);
        when(MockInjector.<EnvMapper>field(query, "envMapper").selectById(3L)).thenReturn(env);
        when(MockInjector.<PipelineMapper>field(query, "pipelineMapper").selectById(5L)).thenReturn(pipeline);
        when(MockInjector.<BuildNodeMapper>field(query, "buildNodeMapper").selectById(anyLong())).thenAnswer(inv -> {
            BuildNode node = new BuildNode();
            node.setName("node-" + inv.getArgument(0));
            return node;
        });
        preflight = wire(new PipelineNodePreflight(), resolver, support, steps);
        ReflectionTestUtils.setField(preflight, "nodeCommandHelper", new NodeCommandHelper());
        ReflectionTestUtils.setField(preflight, "stepExecutors", Collections.singletonList(new DeployStepExecutor()));

        instances = MockInjector.inject(new WorkloadInstanceServiceImpl());
        ReflectionTestUtils.setField(instances, "deployTargetResolver", resolver);
        PipelineJobViewDTO view = new PipelineJobViewDTO();
        view.setServiceId(1L);
        view.setEnvId(3L);
        view.setLatestBuildId(11L);
        when(MockInjector.<PipelineRunService>field(instances, "pipelineRunService").getPipelineJob(11L)).thenReturn(view);
        when(MockInjector.<ServiceMapper>field(instances, "serviceMapper").selectById(1L)).thenReturn(service);
        when(MockInjector.<EnvMapper>field(instances, "envMapper").selectById(3L)).thenReturn(env);
        when(MockInjector.<BuildJobMapper>field(instances, "buildJobMapper").selectOne(any())).thenReturn(job);
        when(MockInjector.<PipelineMapper>field(instances, "pipelineMapper").selectById(5L)).thenReturn(pipeline);
        instanceNodes = MockInjector.field(instances, "nodeCommandHelper");
        instanceDirect = MockInjector.field(instances, "directKubectlRunner");
        instanceCredentials = MockInjector.field(instances, "k8sCredentialService");
        when(instanceCredentials.requireClusterKubeconfig(anyLong(), anyString())).thenAnswer(
                inv -> "own-kubeconfig-" + inv.getArgument(0));
        when(instanceCredentials.resolveKubeconfigContent(any(), any())).thenReturn("legacy-kubeconfig");
        when(instanceCredentials.buildRemoteKubeconfigSetup(anyString(), any(), any())).thenReturn("setup\n");
        NodeCommandHelper.CommandResult ok = new NodeCommandHelper.CommandResult();
        ok.setSuccess(true);
        ok.setOutput("log line");
        when(instanceNodes.runOnNode(any(), anyString(), anyInt())).thenReturn(ok);
        when(instanceDirect.run(anyString(), any(), anyString(), anyInt())).thenReturn(ok);
    }

    private static Cluster cluster(Long id, String name) {
        Cluster cluster = new Cluster();
        cluster.setId(id);
        cluster.setName(name);
        return cluster;
    }

    /** 注入 mock，再把几处共用的真实对象换上（目标类没有的字段跳过） */
    private static <T> T wire(T target, DeployTargetResolver resolver, PipelineJobSupport support,
                              PipelineStepResolveService steps) {
        MockInjector.inject(target);
        for (java.lang.reflect.Field field : target.getClass().getDeclaredFields()) {
            Object value = field.getType() == DeployTargetResolver.class ? resolver
                    : field.getType() == PipelineJobSupport.class ? support
                    : field.getType() == PipelineStepResolveService.class ? steps : null;
            if (value != null) {
                ReflectionTestUtils.setField(target, field.getName(), value);
            }
        }
        return target;
    }

    private void mode(Cluster cluster, String mode, Long proxyNodeId) {
        cluster.setConnectMode(mode);
        cluster.setProxyNodeId(proxyNodeId);
    }

    private PipelineExecutionContext execution() {
        return ReflectionTestUtils.invokeMethod(runner, "buildContext", job, new Service(), env, pipeline);
    }

    private String display() {
        return query.toTaskView(job, job).getDeployNodeDisplay();
    }

    private void viewLogs() {
        instances.podLogs(11L, "api-6c8d7f9b4-xyz12", null, 100, false);
    }

    private void assertDirect(Long clusterId, String name) {
        PipelineExecutionContext context = execution();
        assertTrue(new NodeCommandHelper().resolveDeployTarget(context).isDirect());
        assertEquals(clusterId, new NodeCommandHelper().resolveDeployTarget(context).getClusterId());
        assertEquals(clusterId, context.getEnvironment().getClusterId());
        assertEquals("直连 " + name, display());
        assertDoesNotThrow(() -> preflight.assertNodesSelected(pipeline, env, job.getBuildParameters()));
        viewLogs();
        verify(instanceDirect).run(eq("own-kubeconfig-" + clusterId), eq(name), anyString(), anyInt());
        verify(instanceNodes, never()).runOnNode(any(), anyString(), anyInt());
    }

    private void assertNode(Long nodeId) {
        assertEquals(nodeId, new NodeCommandHelper().resolveDeployTarget(execution()).getNodeId());
        assertTrue(display().contains("node-" + nodeId), display());
        assertDoesNotThrow(() -> preflight.assertNodesSelected(pipeline, env, job.getBuildParameters()));
        viewLogs();
        verify(instanceNodes).runOnNode(eq(nodeId), anyString(), anyInt());
        verify(instanceDirect, never()).run(any(), any(), any(), anyInt());
    }

    @Test
    void directClusterIgnoresThePipelineDeployNode() {
        mode(cluster7, "direct", null);
        assertDirect(7L, "local-k8s");
    }

    @Test
    void directClusterNeedsNoPipelineDeployNode() {
        mode(cluster7, "direct", null);
        pipeline.setDeployNodeId(null);
        assertDirect(7L, "local-k8s");
    }

    @Test
    void proxyClusterUsesItsOwnNode() {
        mode(cluster7, "proxy", 9L);
        assertNode(9L);
    }

    @Test
    void unsetClusterKeepsUsingThePipelineDeployNode() {
        assertNode(5L);
    }

    @Test
    void envWithoutClusterKeepsUsingThePipelineDeployNode() {
        env.setClusterId(null);
        assertNode(5L);
    }

    @Test
    void clusterChosenByTheReleaseTaskWins() {
        mode(cluster7, "proxy", 9L);
        mode(cluster8, "direct", null);
        job.setBuildParameters(ON_CLUSTER_8);
        assertDirect(8L, "remote-k8s");
    }

    @Test
    void deployTaskOnAProxyClusterDoesNotUseTheEnvClusterDirectly() {
        mode(cluster7, "direct", null);
        mode(cluster8, "proxy", 9L);
        job.setBuildParameters(ON_CLUSTER_8);
        assertNode(9L);
    }

    @Test
    void stepSpecificNodeIsShownAndUsedForInstances() {
        mode(cluster7, "direct", null);
        pipeline.setStepsConfig("[{\"stepType\":\"deploy\",\"order\":1,\"nodeSelection\":\"specific\",\"nodeId\":4}]");

        assertTrue(display().contains("node-4"), display());
        viewLogs();
        verify(instanceNodes).runOnNode(eq(4L), anyString(), anyInt());
    }

    @Test
    void nothingConfiguredIsRejectedBeforeRunningAndPointsToTheCluster() {
        pipeline.setDeployNodeId(null);

        BusinessException e = assertThrows(BusinessException.class,
                () -> preflight.assertNodesSelected(pipeline, env, null));
        assertTrue(e.getMessage().contains("集群「local-k8s」"), e.getMessage());
        assertTrue(new NodeCommandHelper().resolveDeployTarget(execution()).isNone());
        // 实例查看一直是在本机查询，老集群保持可用，只是改走不带平台环境变量的执行方式
        viewLogs();
        verify(instanceDirect).run(eq("legacy-kubeconfig"), any(), anyString(), anyInt());
    }

    @Test
    void instanceViewNeverFallsBackToAnotherKubeconfigForDirectClusters() {
        mode(cluster7, "direct", null);
        when(instanceCredentials.requireClusterKubeconfig(7L, "local-k8s"))
                .thenThrow(new BusinessException("集群「local-k8s」没有可用的 Kubeconfig 凭据"));

        assertThrows(BusinessException.class, this::viewLogs);
        verify(instanceDirect, never()).run(any(), any(), any(), anyInt());
    }
}
