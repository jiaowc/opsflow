package com.opsflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.opsflow.api.dto.StatisticsOverviewDTO;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 工作台「最近失败」按真实时间倒序（BP-14）：展示文本只有「月-日 时:分」，
 * 跨年时按文本排序会把去年 12 月排到今年 1 月前面。
 */
@SuppressWarnings("unchecked")
class StatisticsRecentFailuresTest {

    private static BuildJob failedJob(long id, LocalDateTime updateTime) {
        BuildJob job = new BuildJob();
        job.setId(id);
        job.setTaskName("job-" + id);
        job.setStatus("FAILED");
        job.setUpdateTime(updateTime);
        return job;
    }

    @Test
    void crossYearFailuresAreSortedByRealTime() {
        StatisticsServiceImpl service = MockInjector.inject(new StatisticsServiceImpl());
        BuildJobMapper mapper = MockInjector.field(service, "buildJobMapper");
        // 数据库已按 update_time 倒序返回：2027-01-02 在前，2026-12-30 在后
        when(mapper.selectList(any(Wrapper.class))).thenReturn(new ArrayList<>(Arrays.asList(
                failedJob(2L, LocalDateTime.of(2027, 1, 2, 9, 0)),
                failedJob(1L, LocalDateTime.of(2026, 12, 30, 23, 0)))));

        List<StatisticsOverviewDTO.RecentItem> items = ReflectionTestUtils.invokeMethod(
                service, "listRecentFailures", null, StatisticsOverviewDTO.RECENT_LIMIT);

        assertEquals(Arrays.asList(2L, 1L), ids(items));
    }

    @Test
    void sortAndTrimKeepsTheNewestAndPutsItemsWithoutTimeLast() {
        List<StatisticsOverviewDTO.RecentItem> items = new ArrayList<>();
        items.add(item(1L, LocalDateTime.of(2026, 12, 29, 8, 0)));
        items.add(item(2L, null));
        items.add(item(3L, LocalDateTime.of(2027, 1, 1, 8, 0)));
        items.add(item(4L, LocalDateTime.of(2026, 12, 31, 8, 0)));

        List<StatisticsOverviewDTO.RecentItem> result = StatisticsOverviewDTO.sortAndTrimRecent(items, 3);

        assertEquals(Arrays.asList(3L, 4L, 1L), ids(result));
    }

    private static StatisticsOverviewDTO.RecentItem item(long id, LocalDateTime time) {
        StatisticsOverviewDTO.RecentItem item = new StatisticsOverviewDTO.RecentItem();
        item.setId(id);
        item.setSortTime(time);
        item.setTimeText(time == null ? "-" : String.format("%02d-%02d", time.getMonthValue(), time.getDayOfMonth()));
        return item;
    }

    private static List<Long> ids(List<StatisticsOverviewDTO.RecentItem> items) {
        List<Long> ids = new ArrayList<>();
        for (StatisticsOverviewDTO.RecentItem item : items) {
            ids.add(item.getId());
        }
        return ids;
    }
}
