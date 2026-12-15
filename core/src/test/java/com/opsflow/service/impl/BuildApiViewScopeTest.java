package com.opsflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.service.PipelineViewService;
import com.opsflow.service.ProjectAccessService;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * GET /api/build/{jobId}、GET /api/build/jobs 与工作视图一样按视图（环境）隔离（BC-18）。
 */
class BuildApiViewScopeTest {

    private BuildServiceImpl service;
    private BuildJobMapper buildJobMapper;
    private PipelineViewService pipelineViewService;

    @BeforeEach
    void setUp() {
        service = MockInjector.inject(new BuildServiceImpl());
        buildJobMapper = MockInjector.field(service, "buildJobMapper");
        pipelineViewService = MockInjector.field(service, "pipelineViewService");
        ProjectAccessService projectAccessService = MockInjector.field(service, "projectAccessService");
        when(projectAccessService.accessibleServiceIds(null)).thenReturn(null);
        when(buildJobMapper.selectList(any())).thenReturn(new ArrayList<>());
    }

    @Test
    void 看不到任务所在环境时查不到构建状态() {
        BuildJob job = new BuildJob();
        job.setId(40L);
        job.setServiceId(7L);
        job.setEnvId(9L);
        job.setStatus("SUCCESS");
        when(buildJobMapper.selectById(40L)).thenReturn(job);
        doThrow(new BusinessException("无权访问该环境的流水线任务")).when(pipelineViewService).assertAccessibleEnv(9L);

        assertThrows(BusinessException.class, () -> service.getBuildStatus(40L));
    }

    @Test
    void 指定了看不到的环境时不返回构建列表() {
        doThrow(new BusinessException("无权访问该环境的流水线任务")).when(pipelineViewService).assertAccessibleEnv(9L);

        assertThrows(BusinessException.class, () -> service.getBuildJobs(9L));
        verify(buildJobMapper, never()).selectList(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void 不指定环境时只返回可访问环境的构建() {
        when(pipelineViewService.canAccessAllViews()).thenReturn(false);
        when(pipelineViewService.listAccessibleEnvIds()).thenReturn(Collections.singleton(1L));

        service.getBuildJobs(null);

        ArgumentCaptor<QueryWrapper<BuildJob>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(buildJobMapper).selectList(captor.capture());
        String sql = captor.getValue().getCustomSqlSegment();
        assertTrue(sql.contains("env_id IN"), sql);
    }
}
