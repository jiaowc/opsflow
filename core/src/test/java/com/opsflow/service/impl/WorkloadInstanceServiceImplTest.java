package com.opsflow.service.impl;

import com.opsflow.api.dto.PipelineJobViewDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.mapper.ServiceMapper;
import com.opsflow.dao.model.Env;
import com.opsflow.integration.k8s.K8sCredentialService;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.service.PipelineRunService;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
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
}
