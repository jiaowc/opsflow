package com.opsflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.opsflow.api.dto.StatisticsOverviewDTO;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.BuildJobStageMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.BuildJobStage;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 工作台「最近失败」补失败阶段、原因、时间戳（界面改版第 ③ 批）：
 * failedStage = 第一个 FAILURE 阶段名；reason = 该阶段 error_message 摘要，没有则取任务级 error_message 摘要；
 * 不允许看原因（includeReason=false）时 reason 为 null、failedStage 照给；8 条构建的失败阶段一次查出。
 */
@SuppressWarnings("unchecked")
class StatisticsRecentFailureReasonTest {

    private static final LocalDateTime T1 = LocalDateTime.of(2026, 12, 6, 10, 30);

    private StatisticsServiceImpl service;
    private BuildJobMapper jobMapper;
    private BuildJobStageMapper stageMapper;

    @BeforeEach
    void setUp() {
        service = MockInjector.inject(new StatisticsServiceImpl());
        jobMapper = MockInjector.field(service, "buildJobMapper");
        stageMapper = MockInjector.field(service, "buildJobStageMapper");
        when(jobMapper.selectList(any(Wrapper.class))).thenReturn(new ArrayList<>(Arrays.asList(
                job(1L, T1, null),
                job(2L, T1.minusHours(1), "任务级错误：找不到节点\n详细堆栈"),
                job(3L, T1.minusHours(2), null))));
        when(stageMapper.selectList(any(Wrapper.class))).thenReturn(new ArrayList<>(Arrays.asList(
                stage(1L, 3, "后端构建", "FAILURE", "\n  mvn package 失败: [ERROR] Compilation failure  \n第二行"),
                stage(1L, 5, "上传镜像", "FAILURE", "后面的失败阶段不取"),
                stage(3L, 1, "拉取代码", "FAILURE", null))));
    }

    private List<StatisticsOverviewDTO.RecentItem> list(boolean includeReason) {
        return ReflectionTestUtils.invokeMethod(service, "listRecentFailures", null, StatisticsOverviewDTO.RECENT_LIMIT, includeReason);
    }

    @Test
    void fillsFailedStageReasonAndTimeMillis() {
        List<StatisticsOverviewDTO.RecentItem> items = list(true);

        assertEquals(3, items.size());
        StatisticsOverviewDTO.RecentItem a = items.get(0);
        assertEquals("后端构建", a.getFailedStage());
        assertEquals("mvn package 失败: [ERROR] Compilation failure", a.getReason());
        assertEquals(T1.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), a.getTimeMillis());
        assertEquals("12-06 10:30", a.getTimeText());

        // 没有失败阶段：用任务级 error_message 的摘要
        assertNull(items.get(1).getFailedStage());
        assertEquals("任务级错误：找不到节点", items.get(1).getReason());

        // 有失败阶段但阶段和任务都没有错误信息：只有阶段名
        assertEquals("拉取代码", items.get(2).getFailedStage());
        assertNull(items.get(2).getReason());
    }

    @Test
    void withoutPipelineViewReasonIsNullButStageIsGiven() {
        List<StatisticsOverviewDTO.RecentItem> items = list(false);

        assertEquals("后端构建", items.get(0).getFailedStage());
        assertNull(items.get(0).getReason());
        assertNull(items.get(1).getReason());
    }

    @Test
    void failedStagesAreLoadedInOneQuery() {
        list(true);
        verify(stageMapper, times(1)).selectList(any(Wrapper.class));
    }

    @Test
    void noFailuresNoStageQuery() {
        when(jobMapper.selectList(any(Wrapper.class))).thenReturn(new ArrayList<>());
        assertEquals(0, list(true).size());
        verify(stageMapper, times(0)).selectList(any(Wrapper.class));
    }

    private static BuildJob job(long id, LocalDateTime updateTime, String error) {
        BuildJob job = new BuildJob();
        job.setId(id);
        job.setTaskName("job-" + id);
        job.setStatus("FAILED");
        job.setUpdateTime(updateTime);
        job.setErrorMessage(error);
        return job;
    }

    private static BuildJobStage stage(long jobId, int order, String name, String status, String error) {
        BuildJobStage stage = new BuildJobStage();
        stage.setBuildJobId(jobId);
        stage.setStepOrder(order);
        stage.setStepName(name);
        stage.setStatus(status);
        stage.setErrorMessage(error);
        return stage;
    }
}
