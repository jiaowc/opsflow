package com.opsflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.opsflow.api.dto.StatisticsOverviewDTO;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 工作台「最近失败」只显示最近 3 条；「运行中」仍是 8 条（RECENT_LIMIT 不变）。
 */
@SuppressWarnings("unchecked")
class StatisticsOverviewRecentLimitTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 12, 6, 12, 0);

    private static BuildJob job(long id, String status, LocalDateTime updateTime) {
        BuildJob job = new BuildJob();
        job.setId(id);
        job.setTaskName("job-" + id);
        job.setStatus(status);
        job.setUpdateTime(updateTime);
        return job;
    }

    /** 每次查询都返回 10 条（id 1 最新），模拟数据库没按 LIMIT 截断时服务端仍按上限截断 */
    private static List<BuildJob> tenJobs(String status) {
        List<BuildJob> jobs = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            jobs.add(job(i, status, T0.minusMinutes(i)));
        }
        return jobs;
    }

    @Test
    void recentFailuresAreLimitedToThreeNewest() {
        StatisticsServiceImpl service = MockInjector.inject(new StatisticsServiceImpl());
        BuildJobMapper mapper = MockInjector.field(service, "buildJobMapper");
        when(mapper.selectList(any(Wrapper.class))).thenAnswer(inv -> tenJobs("FAILED"));

        StatisticsOverviewDTO dto = service.getOverview(true);

        List<Long> ids = dto.getRecentFailures().stream()
                .map(StatisticsOverviewDTO.RecentItem::getId).collect(Collectors.toList());
        assertEquals(Arrays.asList(1L, 2L, 3L), ids, "最近失败只给最新的 3 条");
    }

    @Test
    void failureQueryUsesLimitThreeAndRunningQueryIsUnchanged() {
        StatisticsServiceImpl service = MockInjector.inject(new StatisticsServiceImpl());
        BuildJobMapper mapper = MockInjector.field(service, "buildJobMapper");
        when(mapper.selectList(any(Wrapper.class))).thenAnswer(inv -> tenJobs("BUILDING"));

        StatisticsOverviewDTO dto = service.getOverview(true);

        ArgumentCaptor<Wrapper<BuildJob>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper, atLeastOnce()).selectList(captor.capture());
        List<String> segments = captor.getAllValues().stream()
                .map(Wrapper::getSqlSegment).collect(Collectors.toList());
        assertTrue(segments.stream().anyMatch(s -> s.endsWith("ORDER BY update_time DESC LIMIT 3")),
                "最近失败的查询带 LIMIT 3：" + segments);
        assertTrue(segments.stream().anyMatch(s -> s.endsWith("ORDER BY update_time DESC LIMIT 24")),
                "运行中的查询仍按 8 条的 3 倍取：" + segments);
        assertEquals(8, dto.getRunningJobs().size(), "运行中仍是 8 条");
        assertEquals(8, StatisticsOverviewDTO.RECENT_LIMIT, "RECENT_LIMIT 保留且仍为 8");
    }
}
