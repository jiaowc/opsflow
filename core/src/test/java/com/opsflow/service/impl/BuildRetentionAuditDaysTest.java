package com.opsflow.service.impl;

import com.opsflow.dao.mapper.AuditLogMapper;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.BuildJobStageMapper;
import com.opsflow.integration.pipeline.StageLogStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 定时清理、手动清理和预览的审计部分都按生效天数（页面设置优先于配置文件） */
class BuildRetentionAuditDaysTest {

    private final Map<String, String> rows = new HashMap<>();
    private final AuditLogMapper auditLogMapper = mock(AuditLogMapper.class);
    private final BuildRetentionServiceImpl retention = new BuildRetentionServiceImpl();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(retention, "buildJobMapper", mock(BuildJobMapper.class));
        ReflectionTestUtils.setField(retention, "buildJobStageMapper", mock(BuildJobStageMapper.class));
        ReflectionTestUtils.setField(retention, "stageLogStore", mock(StageLogStore.class));
        ReflectionTestUtils.setField(retention, "auditLogMapper", auditLogMapper);
        ReflectionTestUtils.setField(retention, "auditRetentionService",
                AuditRetentionServiceImplTestAccess.service(rows, auditLogMapper, 180));
        ReflectionTestUtils.setField(retention, "enabled", true);
        // 构建日志和构建记录不在这里测
        ReflectionTestUtils.setField(retention, "logDays", 0);
        ReflectionTestUtils.setField(retention, "recordDays", 0);
        ReflectionTestUtils.setField(retention, "inboxReadDays", 0);
        when(auditLogMapper.delete(any())).thenReturn(7);
        when(auditLogMapper.selectCount(any())).thenReturn(9L);
    }

    @Test
    void 没有页面设置时按配置文件() {
        Map<String, Object> r = retention.runCleanup(true);
        assertEquals(180, r.get("auditDays"));
        assertEquals(9, r.get("deletedAuditLogs"));
    }

    @Test
    void 定时清理按页面设置的天数() {
        rows.put("retention.auditDays", "60");
        retention.scheduledCleanup();
        verify(auditLogMapper).delete(any());
        assertEquals(60, retention.runCleanup(true).get("auditDays"));
    }

    @Test
    void 页面设为永久保留时不删审计() {
        rows.put("retention.auditDays", "0");
        Map<String, Object> r = retention.runCleanup(false);
        assertEquals(0, r.get("auditDays"));
        assertEquals(0, r.get("deletedAuditLogs"));
        retention.scheduledCleanup();
        verify(auditLogMapper, never()).delete(any());
    }
}
