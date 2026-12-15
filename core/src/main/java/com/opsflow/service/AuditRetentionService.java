package com.opsflow.service;

import java.util.Map;

/**
 * 操作审计保留天数。页面设置（system_config 里 retention.auditDays）优先，没有时按配置文件 opsflow.retention.audit-days。
 * 0 表示永久保留；页面只能设 0 或 {@link #MIN_DAYS}～{@link #MAX_DAYS}。
 */
public interface AuditRetentionService {

    String CONFIG_TYPE = "retention";
    String AUDIT_DAYS_KEY = "auditDays";
    int MIN_DAYS = 30;
    int MAX_DAYS = 3650;

    /** 当前生效天数，0 = 永久保留（不清理） */
    int effectiveDays();

    /** {days, source(page/config), configDays, enabled, dailyTime, cron, minDays, maxDays} */
    Map<String, Object> status();

    /** 校验后保存为页面设置，不合法抛 BusinessException */
    void save(int days);

    /** 删除页面设置，恢复按配置文件 */
    void reset();

    /** 按给定天数现在会删掉多少条审计（只统计），0 返回 0 */
    long countExpired(int days);

    /** 只接受整数类型的 0 或 MIN_DAYS～MAX_DAYS，否则抛 BusinessException */
    int parseDays(Object raw);
}
