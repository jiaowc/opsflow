package com.opsflow.web.controller;

import com.opsflow.api.dto.StatisticsOverviewDTO;
import com.opsflow.service.StatisticsService;
import com.opsflow.service.impl.PermissionServiceImpl;
import com.opsflow.support.MockInjector;
import com.opsflow.web.security.SessionPermissionResolver;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 工作台概览：接口 statistics:view 或 pipeline:view 任一即可；
 * 最近失败的原因（来自阶段日志）只给有 pipeline:view（或 *）的用户，只有 statistics:view 时不给。
 */
class StatisticsControllerReasonPermissionTest {

    private StatisticsService overviewWith(List<String> permissions) {
        StatisticsController controller = MockInjector.inject(new StatisticsController());
        // 权限匹配用真实实现（含 * 通配）
        ReflectionTestUtils.setField(controller, "permissionService", new PermissionServiceImpl());
        SessionPermissionResolver resolver = MockInjector.field(controller, "sessionPermissionResolver");
        MockHttpSession session = new MockHttpSession();
        when(resolver.resolvePermissions(session)).thenReturn(permissions);
        StatisticsService service = MockInjector.field(controller, "statisticsService");
        when(service.getOverview(org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(new StatisticsOverviewDTO());
        controller.overview(session);
        return service;
    }

    @Test
    void onlyStatisticsViewGetsNoReason() {
        verify(overviewWith(Collections.singletonList("statistics:view"))).getOverview(false);
    }

    @Test
    void pipelineViewGetsReason() {
        verify(overviewWith(Arrays.asList("statistics:view", "pipeline:view"))).getOverview(true);
    }

    @Test
    void wildcardGetsReason() {
        verify(overviewWith(Collections.singletonList("*"))).getOverview(true);
    }
}
