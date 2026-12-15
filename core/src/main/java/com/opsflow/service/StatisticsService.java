package com.opsflow.service;

import com.opsflow.api.dto.StatisticsOverviewDTO;

public interface StatisticsService {

    /**
     * 首页概览：行动指标 + 趋势 + 漏斗 + 最近失败
     */
    default StatisticsOverviewDTO getOverview() {
        return getOverview(true);
    }

    /**
     * @param includeFailureReason 是否给「最近失败」填失败原因（来自阶段日志，调用方按 pipeline:view 判断）
     */
    StatisticsOverviewDTO getOverview(boolean includeFailureReason);
}
