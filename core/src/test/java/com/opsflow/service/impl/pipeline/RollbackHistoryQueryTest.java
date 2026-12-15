package com.opsflow.service.impl.pipeline;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.opsflow.common.constant.BuildStatus;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 历史成功镜像的取数规则：回滚候选和「上一个版本」共用 */
@SuppressWarnings("unchecked")
class RollbackHistoryQueryTest {

    private RollbackHistoryQuery query;
    private BuildJobMapper mapper;

    @BeforeEach
    void setUp() {
        query = new RollbackHistoryQuery();
        mapper = mock(BuildJobMapper.class);
        ReflectionTestUtils.setField(query, "buildJobMapper", mapper);
        ReflectionTestUtils.setField(query, "support", MockInjector.inject(new PipelineJobSupport()));
    }

    private static BuildJob job(long id, String image, String params) {
        BuildJob j = new BuildJob();
        j.setId(id);
        j.setStatus(BuildStatus.SUCCESS);
        j.setImageFullName(image);
        j.setBuildParameters(params);
        return j;
    }

    private String sqlOf(Wrapper<BuildJob> wrapper) {
        return ((QueryWrapper<BuildJob>) wrapper).getCustomSqlSegment();
    }

    @Test
    void beforeLimitsToJobsCreatedEarlier() {
        when(mapper.selectList(any(Wrapper.class))).thenReturn(Arrays.asList(job(1, "reg/p/a:1", null)));
        LocalDateTime before = LocalDateTime.of(2026, 12, 3, 17, 47, 39);

        query.listSuccessfulJobsWithImage(3L, 1L, before);

        ArgumentCaptor<Wrapper<BuildJob>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectList(captor.capture());
        String sql = sqlOf(captor.getValue());
        assertTrue(sql.contains("create_time <"), "只取早于这次发布的记录: " + sql);
        assertTrue(sql.contains("ORDER BY create_time DESC"), sql);
    }

    @Test
    void withoutBeforeThereIsNoTimeLimit() {
        when(mapper.selectList(any(Wrapper.class))).thenReturn(Arrays.asList(job(1, "reg/p/a:1", null)));

        query.listSuccessfulJobsWithImage(3L, 1L);

        ArgumentCaptor<Wrapper<BuildJob>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectList(captor.capture());
        assertFalse(sqlOf(captor.getValue()).contains("create_time <"));
    }

    @Test
    void jobsWithoutAnyImageAreDropped() {
        when(mapper.selectList(any(Wrapper.class))).thenReturn(Arrays.asList(
                job(1, "reg/p/a:1", null),
                job(2, null, "{\"imageFullName\":\"reg/p/a:2\"}"),
                job(3, " ", "{\"image\":\"reg/p/a:3\"}"),
                job(4, null, "{\"branch\":\"main\"}")));

        List<Long> ids = query.listSuccessfulJobsWithImage(3L, 1L, null).stream()
                .map(BuildJob::getId).collect(Collectors.toList());

        assertEquals(Arrays.asList(1L, 2L, 3L), ids);
    }

    @Test
    void missingServiceOrEnvReturnsNothingWithoutQuerying() {
        assertTrue(query.listSuccessfulJobsWithImage(null, 1L, null).isEmpty());
        assertTrue(query.listSuccessfulJobsWithImage(3L, null, null).isEmpty());
        verify(mapper, never()).selectList(any(Wrapper.class));
    }

    @Test
    void imageAndTagFallBackToBuildParameters() {
        BuildJob column = job(1, "reg/p/a:1.0", "{\"imageFullName\":\"reg/p/a:other\"}");
        column.setImageTag("1.0");
        BuildJob params = job(2, null, "{\"image\":\"reg/p/a:2.0\"}");
        BuildJob none = job(3, null, null);

        assertEquals("reg/p/a:1.0", query.imageOf(column));
        assertEquals("1.0", query.tagOf(column));
        assertEquals("reg/p/a:2.0", query.imageOf(params));
        assertEquals("2.0", query.tagOf(params), "没有 tag 列和参数时从镜像地址截取");
        assertNull(query.imageOf(none));
        assertNull(query.tagOf(none));
    }
}
