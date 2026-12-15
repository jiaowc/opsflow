package com.opsflow.service.impl;

import com.opsflow.api.dto.BuildRequest;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.mapper.ServiceMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.Env;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.dao.model.Service;
import com.opsflow.service.impl.pipeline.PipelineJobSupport;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 编辑任务不能改成另一个已有任务的分组（任务名 + 服务 + 环境 + 模版）：
 * 以前会把两组历史永久合并，推送构建开关挂在旧锚点上，页面看不到也关不掉。
 */
class PipelineJobEditGroupConflictTest {

    private PipelineRunServiceImpl service;
    private BuildJobMapper buildJobMapper;
    private BuildJob jobA;

    @BeforeEach
    void setUp() {
        service = MockInjector.inject(new PipelineRunServiceImpl());
        buildJobMapper = MockInjector.field(service, "buildJobMapper");
        PipelineJobSupport support = MockInjector.field(service, "support");
        ServiceMapper serviceMapper = MockInjector.field(service, "serviceMapper");
        EnvMapper envMapper = MockInjector.field(service, "envMapper");
        PipelineMapper pipelineMapper = MockInjector.field(service, "pipelineMapper");

        jobA = job(10L, "a-task");
        BuildJob jobA2 = job(12L, "a-task");
        // 另一个已有任务 B，锚点 ID 5
        BuildJob jobB = job(5L, "b-task");
        when(buildJobMapper.selectById(12L)).thenReturn(jobA2);
        when(support.resolveAnchorJob(any(BuildJob.class))).thenAnswer(inv -> {
            BuildJob j = inv.getArgument(0);
            if ("b-task".equals(j.getTaskName()) && !Long.valueOf(10L).equals(j.getId()) && !Long.valueOf(12L).equals(j.getId())) {
                return jobB;
            }
            return "a-task".equals(j.getTaskName()) || Long.valueOf(10L).equals(j.getId())
                    || Long.valueOf(12L).equals(j.getId()) ? jobA : j;
        });
        when(support.resolveLatestJobInGroup(any(BuildJob.class))).thenReturn(jobA2);
        when(support.listJobsInGroup(any(BuildJob.class))).thenReturn(Arrays.asList(jobA, jobA2));

        Service svc = new Service();
        svc.setId(1L);
        svc.setName("order");
        when(serviceMapper.selectById(1L)).thenReturn(svc);
        Env env = new Env();
        env.setId(10L);
        when(envMapper.selectById(10L)).thenReturn(env);
        Pipeline pipeline = new Pipeline();
        pipeline.setId(5L);
        pipeline.setStatus(1);
        when(pipelineMapper.selectById(5L)).thenReturn(pipeline);
    }

    private static BuildJob job(Long id, String name) {
        BuildJob j = new BuildJob();
        j.setId(id);
        j.setTaskName(name);
        j.setServiceId(1L);
        j.setEnvId(10L);
        j.setPipelineTemplateId(5L);
        j.setBranch("main");
        return j;
    }

    private static BuildRequest request(String taskName) {
        BuildRequest r = new BuildRequest();
        r.setTaskName(taskName);
        r.setServiceId(1L);
        r.setEnvId(10L);
        r.setPipelineTemplateId(5L);
        r.setBranch("dev");
        return r;
    }

    @Test
    void editIntoAnotherTasksGroupIsRejected() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.updatePipelineJob(12L, request("b-task")));

        assertTrue(e.getMessage().contains("b-task"), e.getMessage());
        verify(buildJobMapper, never()).updateById(any(BuildJob.class));
    }

    @Test
    void editKeepingTheSameGroupIsAllowed() {
        assertDoesNotThrow(() -> service.updatePipelineJob(12L, request("a-task")));

        verify(buildJobMapper, atLeastOnce()).updateById(any(BuildJob.class));
    }

    @Test
    void renameToANewGroupIsAllowed() {
        assertDoesNotThrow(() -> service.updatePipelineJob(12L, request("c-task")));

        verify(buildJobMapper, atLeastOnce()).updateById(any(BuildJob.class));
    }
}
