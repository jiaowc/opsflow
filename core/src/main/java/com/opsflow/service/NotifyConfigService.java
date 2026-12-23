package com.opsflow.service;

/**
 * 通知相关开关（系统设置 → 通知设置）
 */
public interface NotifyConfigService {

    /** 流水线构建/发布结果是否给触发人发站内信（默认开）。审批待办的站内信固定发送，没有开关 */
    boolean isPipelineInboxEnabled();
}
