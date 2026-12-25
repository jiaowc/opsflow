package com.opsflow.service.impl;

import com.opsflow.api.dto.PipelineJobViewDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.mapper.ServiceMapper;
import com.opsflow.dao.model.Cluster;
import com.opsflow.dao.model.Env;
import com.opsflow.integration.k8s.K8sCredentialService;
import com.opsflow.integration.pipeline.DeployTarget;
import com.opsflow.integration.pipeline.DirectKubectlRunner;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.service.PipelineRunService;
import com.opsflow.service.impl.pipeline.DeployTargetResolver;
import com.opsflow.support.FakeKubectl;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pod 日志、事件只能看本服务 Deployment 的 Pod（BC-22）：
 * 同命名空间里名字以「本服务 Deployment 名-」开头的别的服务的 Pod 不能看。
 */
class WorkloadInstanceServiceImplTest {

    /** 假集群：脚本里带「按 Deployment 选择器 + Pod 名」的归属检查时，api-admin 的 Pod 查不到 */
    private static final String NOT_OWNED = "__OPSFLOW_NOT_OWNED__";

    private WorkloadInstanceServiceImpl service;
    private NodeCommandHelper nodeCommandHelper;

    @BeforeEach
    void setUp() {
        service = MockInjector.inject(new WorkloadInstanceServiceImpl());
        PipelineRunService pipelineRunService = MockInjector.field(service, "pipelineRunService");
        ServiceMapper serviceMapper = MockInjector.field(service, "serviceMapper");
        EnvMapper envMapper = MockInjector.field(service, "envMapper");
        K8sCredentialService k8s = MockInjector.field(service, "k8sCredentialService");
        nodeCommandHelper = MockInjector.field(service, "nodeCommandHelper");

        PipelineJobViewDTO job = new PipelineJobViewDTO();
        job.setServiceId(7L);
        job.setEnvId(3L);
        when(pipelineRunService.getPipelineJob(1L)).thenReturn(job);
        com.opsflow.dao.model.Service api = new com.opsflow.dao.model.Service();
        api.setCode("api");
        api.setK8sDeployment("api");
        when(serviceMapper.selectById(7L)).thenReturn(api);
        Env env = new Env();
        env.setName("dev");
        env.setK8sNamespace("dev");
        env.setClusterId(2L);
        when(envMapper.selectById(3L)).thenReturn(env);
        when(MockInjector.<DeployTargetResolver>field(service, "deployTargetResolver")
                .resolveForDeployStep(any(), any(), any())).thenReturn(DeployTarget.of(null, 5L));
        when(k8s.resolveKubeconfigContent(any(), any())).thenReturn("kubeconfig");
        when(k8s.buildRemoteKubeconfigSetup(anyString(), any(), any())).thenReturn("export KUBECONFIG=/tmp/x\n");

        when(nodeCommandHelper.runOnNode(any(), anyString(), anyInt())).thenAnswer(inv -> {
            String script = inv.getArgument(1);
            NodeCommandHelper.CommandResult r = new NodeCommandHelper.CommandResult();
            if (script.contains("metadata.name=api-admin-")) {
                r.setSuccess(false);
                r.setExitCode(3);
                r.setOutput(NOT_OWNED + "\n");
            } else {
                r.setSuccess(true);
                r.setOutput(script.contains(" get events ") ? "{\"items\":[]}" : "2026-12-03T00:00:00Z log line\n");
            }
            return r;
        });
    }

    @Test
    void 不能看前缀相同的别的服务的Pod日志() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.podLogs(1L, "api-admin-7d9f8c6b5-abcde", null, 100, false));
        assertEquals("Pod 不属于当前服务", e.getMessage());
    }

    @Test
    void 不能看前缀相同的别的服务的Pod事件() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.podEvents(1L, "api-admin-7d9f8c6b5-abcde"));
        assertEquals("Pod 不属于当前服务", e.getMessage());
    }

    @Test
    void 本服务的Pod照常看日志_脚本按选择器和Pod名检查归属() {
        String logs = service.podLogs(1L, "api-6c8d7f9b4-xyz12", null, 100, false);

        assertTrue(logs.contains("log line"), logs);
        ArgumentCaptor<String> script = ArgumentCaptor.forClass(String.class);
        verify(nodeCommandHelper).runOnNode(any(), script.capture(), anyInt());
        String s = script.getValue();
        assertTrue(s.contains("-l \"${SEL%,}\""), s);
        assertTrue(s.contains("metadata.name=api-6c8d7f9b4-xyz12"), s);
        // 选择器为空时 -l "" 会匹配全部 Pod，必须直接判定不属于
        assertTrue(s.contains("[ -n \"${SEL%,}\" ] || { echo " + NOT_OWNED), s);
        // 查不到 Pod 时 kubectl 退出码为 0、只在 stderr 输出提示，必须按 pod/ 前缀判断
        assertTrue(s.contains("case \"$OWN\" in pod/*) ;; *) echo " + NOT_OWNED), s);
    }

    @Test
    void 名字前缀都不对的Pod不连集群直接拒绝() {
        assertThrows(BusinessException.class, () -> service.podLogs(1L, "redis-0", null, 100, false));
        verify(nodeCommandHelper, org.mockito.Mockito.never()).runOnNode(any(), anyString(), anyInt());
    }

    /** 官方镜像的 /bin/sh 是 dash，它的 echo 会把 JSON 里的 \n 变成真换行，解析就失败 */
    @Test
    void 直连集群时返回里带反斜杠转义也能解析(@TempDir Path dir) throws Exception {
        FakeKubectl kubectl = directCluster(dir);
        kubectl.script("case \"$*\" in\n"
                + "*go-template*) printf 'app=api,';;\n"
                + "*'get deployment/api'*) cat <<'JSON'\n"
                + "{\"metadata\":{\"annotations\":{\"last-applied\":\"{\\\"a\\\":1}\\n\"}},\"spec\":{\"replicas\":2}}\n"
                + "JSON\n;;\n"
                + "*'get pods'*) cat <<'JSON'\n"
                + "{\"items\":[{\"metadata\":{\"name\":\"api-6c8d7f9b4-xyz12\",\"annotations\":{\"last-applied\":\"b\\n\\tc\"}}}]}\n"
                + "JSON\n;;\nesac");

        Map<String, Object> result = service.listInstances(1L);

        assertEquals(2, ((Map<?, ?>) result.get("summary")).get("replicas"));
        assertEquals("api-6c8d7f9b4-xyz12", ((Map<?, ?>) ((List<?>) result.get("pods")).get(0)).get("name"));
    }

    @Test
    void 直连集群时日志和事件里的反斜杠原样返回(@TempDir Path dir) throws Exception {
        directCluster(dir).script("case \"$*\" in\n"
                + "*go-template*) printf 'app=api,';;\n"
                + "*'-o name'*) echo pod/api-6c8d7f9b4-xyz12;;\n"
                + "*' logs '*) printf '%s\\n' 'path=C:\\new';;\n"
                + "*'get events'*) printf '%s\\n' '{\"items\":[{\"message\":\"a\\nb\"}]}';;\nesac");

        assertEquals("path=C:\\new", service.podLogs(1L, "api-6c8d7f9b4-xyz12", null, 100, false));
        assertEquals("a\nb", service.podEvents(1L, "api-6c8d7f9b4-xyz12").get(0).get("message"));
    }

    @Test
    void 直连集群时报错原样显示(@TempDir Path dir) throws Exception {
        directCluster(dir).script("case \"$*\" in *raw=/version*) ;; *) printf '%s\\n' 'error: bad \\n value'; exit 1;; esac");

        BusinessException e = assertThrows(BusinessException.class, () -> service.listInstances(1L));

        assertTrue(e.getMessage().contains("bad \\n value"), e.getMessage());
    }

    /** 不依赖运行测试的机器上 sh 是哪一种 */
    @Test
    void 脚本不用echo输出命令结果() {
        assertThrows(BusinessException.class, () -> service.listInstances(1L));
        service.podLogs(1L, "api-6c8d7f9b4-xyz12", null, 100, false);
        service.podEvents(1L, "api-6c8d7f9b4-xyz12");

        ArgumentCaptor<String> script = ArgumentCaptor.forClass(String.class);
        verify(nodeCommandHelper, times(3)).runOnNode(any(), script.capture(), anyInt());
        for (String s : script.getAllValues()) {
            assertFalse(s.contains("echo \"$"), s);
        }
    }

    private FakeKubectl directCluster(Path dir) throws Exception {
        Cluster cluster = new Cluster();
        cluster.setId(2L);
        cluster.setName("local-k8s");
        cluster.setConnectMode("direct");
        when(MockInjector.<DeployTargetResolver>field(service, "deployTargetResolver")
                .resolveForDeployStep(any(), any(), any())).thenReturn(DeployTarget.of(cluster, null));
        when(MockInjector.<K8sCredentialService>field(service, "k8sCredentialService")
                .requireClusterKubeconfig(any(), any())).thenReturn(FakeKubectl.KUBECONFIG);
        DirectKubectlRunner runner = new DirectKubectlRunner();
        FakeKubectl kubectl = new FakeKubectl(dir);
        kubectl.install(runner);
        ReflectionTestUtils.setField(service, "directKubectlRunner", runner);
        return kubectl;
    }
}
