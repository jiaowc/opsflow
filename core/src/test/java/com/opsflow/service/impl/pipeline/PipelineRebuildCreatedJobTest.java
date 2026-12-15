package com.opsflow.service.impl.pipeline;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.opsflow.api.dto.BuildResponse;
import com.opsflow.common.constant.BuildStatus;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.Env;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 新建时只保存、没运行（状态 CREATED）的任务，第一次点「运行」：在这条记录上开始构建，不再另建一条；
 * 只有状态仍是 CREATED 时才改成 BUILDING（同时点两次只有一次生效）。
 */
class PipelineRebuildCreatedJobTest {

    private PipelineRebuildService rebuild;
    private BuildJobMapper buildJobMapper;
    private PipelineJobRunner runner;
    private BuildJob created;

    @BeforeEach
    void setUp() {
        rebuild = MockInjector.inject(new PipelineRebuildService());
        buildJobMapper = MockInjector.field(rebuild, "buildJobMapper");
        runner = MockInjector.field(rebuild, "runner");
        PipelineJobSupport support = MockInjector.field(rebuild, "support");

        created = new BuildJob();
        created.setId(40L);
        created.setJobNumber("BUILD-1");
        created.setTaskName("order");
        created.setServiceId(1L);
        created.setEnvId(10L);
        created.setBranch("main");
        created.setPipelineTemplateId(5L);
        created.setStatus(BuildStatus.CREATED);
        created.setBuildParameters("{\"creatorUsername\":\"alice\"}");
        when(buildJobMapper.selectById(40L)).thenReturn(created);
        when(support.resolveAnchorJob(any(BuildJob.class))).thenReturn(created);
        when(support.resolveLatestJobInGroup(any(BuildJob.class))).thenReturn(created);
        when(support.getCurrentUserId()).thenReturn(7L);
        when(support.getCurrentUsername()).thenReturn("bob");

        Pipeline pipeline = new Pipeline();
        pipeline.setId(5L);
        pipeline.setPipelineType("cicd");
        pipeline.setStatus(1);
        when(MockInjector.<PipelineMapper>field(rebuild, "pipelineMapper").selectById(5L)).thenReturn(pipeline);
        Env env = new Env();
        env.setId(10L);
        env.setEnvType("nonprod");
        when(MockInjector.<EnvMapper>field(rebuild, "envMapper").selectById(10L)).thenReturn(env);
    }

    @Test
    @SuppressWarnings("unchecked")
    void firstRunStartsTheCreatedRecordInsteadOfInsertingNewOne() {
        when(buildJobMapper.update(any(BuildJob.class), any(Wrapper.class))).thenReturn(1);

        BuildResponse response = rebuild.rebuildPipelineJob(40L);

        verify(buildJobMapper, never()).insert(any(BuildJob.class));
        ArgumentCaptor<BuildJob> update = ArgumentCaptor.forClass(BuildJob.class);
        ArgumentCaptor<Wrapper<BuildJob>> where = ArgumentCaptor.forClass(Wrapper.class);
        verify(buildJobMapper).update(update.capture(), where.capture());
        assertEquals(BuildStatus.BUILDING, update.getValue().getStatus());
        assertNotNull(update.getValue().getStartTime());
        assertEquals(7L, update.getValue().getCreatorId(), "记成这次点「运行」的人");
        assertTrue(update.getValue().getBuildParameters().contains("\"creatorUsername\":\"bob\""));
        String sql = where.getValue().getSqlSegment();
        assertTrue(sql.contains("id") && sql.contains("status"), "只在仍是 CREATED 时更新: " + sql);
        verify(runner).launchJob(40L);
        assertEquals(40L, response.getJobId());
        assertEquals("BUILD-1", response.getJobNumber());
        assertEquals(BuildStatus.BUILDING, response.getStatus());
    }

    @Test
    @SuppressWarnings("unchecked")
    void concurrentSecondClickIsRejectedAndNothingLaunches() {
        when(buildJobMapper.update(any(BuildJob.class), any(Wrapper.class))).thenReturn(0);

        BusinessException e = assertThrows(BusinessException.class, () -> rebuild.rebuildPipelineJob(40L));

        assertTrue(e.getMessage().contains("构建中"), e.getMessage());
        verify(runner, never()).launchJob(any());
        verify(buildJobMapper, never()).insert(any(BuildJob.class));
    }
}
