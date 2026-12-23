package com.opsflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.mockito.ArgumentCaptor;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 编辑流水线任务的副本数：整组记录一起改；不带字段表示不改，带 null 表示改回跟随环境；超出 0 ~ 100 拒绝。
 */
class PipelineJobEditReplicasTest {

    private PipelineRunServiceImpl service;
    private BuildJobMapper buildJobMapper;

    @BeforeEach
    void setUp() {
        service = MockInjector.inject(new PipelineRunServiceImpl());
        buildJobMapper = MockInjector.field(service, "buildJobMapper");
        PipelineJobSupport support = MockInjector.field(service, "support");
        BuildJob first = job(10L);
        BuildJob latest = job(12L);
        when(buildJobMapper.selectById(12L)).thenReturn(latest);
        when(support.resolveAnchorJob(any(BuildJob.class))).thenReturn(first);
        when(support.resolveLatestJobInGroup(any(BuildJob.class))).thenReturn(latest);
        when(support.listJobsInGroup(any(BuildJob.class))).thenReturn(Arrays.asList(first, latest));

        Service svc = new Service();
        svc.setId(1L);
        svc.setName("order");
        when(MockInjector.<ServiceMapper>field(service, "serviceMapper").selectById(1L)).thenReturn(svc);
        Env env = new Env();
        env.setId(10L);
        when(MockInjector.<EnvMapper>field(service, "envMapper").selectById(10L)).thenReturn(env);
        Pipeline pipeline = new Pipeline();
        pipeline.setId(5L);
        pipeline.setStatus(1);
        when(MockInjector.<PipelineMapper>field(service, "pipelineMapper").selectById(5L)).thenReturn(pipeline);
    }

    private static BuildJob job(Long id) {
        BuildJob j = new BuildJob();
        j.setId(id);
        j.setTaskName("order");
        j.setServiceId(1L);
        j.setEnvId(10L);
        j.setPipelineTemplateId(5L);
        j.setBranch("main");
        j.setReplicas(3);
        return j;
    }

    private static BuildRequest parse(String extra) throws Exception {
        return new ObjectMapper().readValue("{\"taskName\":\"order\",\"serviceId\":1,\"envId\":10,"
                + "\"pipelineTemplateId\":5,\"branch\":\"dev\"" + extra + "}", BuildRequest.class);
    }

    @SuppressWarnings("unchecked")
    private UpdateWrapper<BuildJob> replicasUpdate() {
        ArgumentCaptor<Wrapper<BuildJob>> where = ArgumentCaptor.forClass(Wrapper.class);
        verify(buildJobMapper).update(isNull(), where.capture());
        return (UpdateWrapper<BuildJob>) where.getValue();
    }

    @Test
    void setValueUpdatesTheWholeGroup() throws Exception {
        service.updatePipelineJob(12L, parse(",\"replicas\":5"));
        UpdateWrapper<BuildJob> update = replicasUpdate();
        assertTrue(update.getSqlSet().contains("replicas"), update.getSqlSet());
        assertTrue(update.getParamNameValuePairs().containsValue(5));
        assertTrue(update.getSqlSegment().contains("id IN"), update.getSqlSegment());
        assertTrue(update.getParamNameValuePairs().values().containsAll(Arrays.asList(10L, 12L)),
                update.getParamNameValuePairs().toString());
    }

    @Test
    void explicitNullMeansFollowEnv() throws Exception {
        service.updatePipelineJob(12L, parse(",\"replicas\":null"));
        UpdateWrapper<BuildJob> update = replicasUpdate();
        assertTrue(update.getSqlSet().contains("replicas"), update.getSqlSet());
        assertNull(update.getParamNameValuePairs().get("MPGENVAL1"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void missingFieldKeepsTheValue() throws Exception {
        // 旧前端编辑任务时不带 replicas，不能把已设置的副本数清掉
        service.updatePipelineJob(12L, parse(""));
        verify(buildJobMapper, never()).update(isNull(), any(Wrapper.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void outOfRangeIsRejected() throws Exception {
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.updatePipelineJob(12L, parse(",\"replicas\":101")));
        assertTrue(e.getMessage().contains("副本数"), e.getMessage());
        verify(buildJobMapper, never()).update(isNull(), any(Wrapper.class));
        verify(buildJobMapper, never()).updateById(any(BuildJob.class));
    }

    @Test
    void validRangeIncludesZero() throws Exception {
        service.updatePipelineJob(12L, parse(",\"replicas\":0"));
        assertEquals(Integer.valueOf(0), replicasUpdate().getParamNameValuePairs().get("MPGENVAL1"));
    }
}
