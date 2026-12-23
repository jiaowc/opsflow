package com.opsflow.service.impl;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.AuditLogMapper;
import com.opsflow.service.AuditRetentionService;
import com.opsflow.service.SystemConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 审计保留天数：页面设置优先于配置文件，取值校验，恢复按配置文件，预览计数 */
class AuditRetentionServiceImplTest {

    /** 内存里的 system_config，get 同 SystemConfigServiceImpl：去空白，空串当没有 */
    static SystemConfigService inMemoryConfig(Map<String, String> rows) {
        SystemConfigService config = mock(SystemConfigService.class);
        when(config.get(anyString(), anyString())).thenAnswer(inv -> {
            String v = rows.get(inv.getArgument(0) + "." + inv.getArgument(1));
            return v == null || v.trim().isEmpty() ? null : v.trim();
        });
        doAnswer(inv -> {
            rows.put(inv.getArgument(0) + "." + inv.getArgument(1), inv.getArgument(2));
            return null;
        }).when(config).save(anyString(), anyString(), any(), any());
        return config;
    }

    static AuditRetentionServiceImpl service(SystemConfigService config, AuditLogMapper mapper, int configDays) {
        AuditRetentionServiceImpl s = new AuditRetentionServiceImpl();
        ReflectionTestUtils.setField(s, "systemConfigService", config);
        ReflectionTestUtils.setField(s, "auditLogMapper", mapper);
        ReflectionTestUtils.setField(s, "configDays", configDays);
        ReflectionTestUtils.setField(s, "enabled", true);
        ReflectionTestUtils.setField(s, "cron", "0 30 3 * * ?");
        return s;
    }

    private final Map<String, String> rows = new HashMap<>();
    private final AuditLogMapper mapper = mock(AuditLogMapper.class);
    private AuditRetentionServiceImpl service;

    @BeforeEach
    void setUp() {
        service = service(inMemoryConfig(rows), mapper, 180);
    }

    @Test
    void 没有页面设置时按配置文件() {
        assertEquals(180, service.effectiveDays());
        Map<String, Object> s = service.status();
        assertEquals(180, s.get("days"));
        assertEquals("config", s.get("source"));
        assertEquals(180, s.get("configDays"));
        assertEquals(true, s.get("enabled"));
        assertEquals("03:30", s.get("dailyTime"));
        assertEquals("0 30 3 * * ?", s.get("cron"));
        assertEquals(30, s.get("minDays"));
        assertEquals(3650, s.get("maxDays"));
    }

    @Test
    void 页面设置优先_0表示永久保留() {
        service.save(90);
        assertEquals("90", rows.get("retention.auditDays"));
        assertEquals(90, service.effectiveDays());
        assertEquals("page", service.status().get("source"));
        assertEquals(180, service.status().get("configDays"));

        service.save(0);
        assertEquals(0, service.effectiveDays());
        assertEquals("page", service.status().get("source"));
    }

    @Test
    void 恢复按配置文件() {
        service.save(90);
        service.reset();
        assertEquals(180, service.effectiveDays());
        assertEquals("config", service.status().get("source"));
    }

    /** 有人直接改库写了不合法的值：不用它，按配置文件 */
    @ParameterizedTest
    @ValueSource(strings = {"abc", "10", "-1", "4000", "30.5"})
    void 库里的值不合法时按配置文件(String stored) {
        rows.put("retention.auditDays", stored);
        assertEquals(180, service.effectiveDays());
        assertEquals("config", service.status().get("source"));
    }

    @Test
    void 配置文件小于等于0时按永久保留显示() {
        service = service(inMemoryConfig(rows), mapper, -5);
        assertEquals(0, service.effectiveDays());
        assertEquals(-5, service.status().get("configDays"));
    }

    @Test
    void 校验边界() {
        assertEquals(30, service.parseDays(30));
        assertEquals(3650, service.parseDays(3650));
        assertEquals(0, service.parseDays(0));
        assertEquals(365, service.parseDays(365L));
        for (Object bad : new Object[]{29, 3651, -1, 30.5, "90", null, true}) {
            BusinessException e = assertThrows(BusinessException.class, () -> service.parseDays(bad), String.valueOf(bad));
            assertEquals("保留天数只能是 0（永久保留）或 30～3650 之间的整数", e.getMessage());
        }
        assertThrows(BusinessException.class, () -> service.save(29));
        assertNull(rows.get("retention.auditDays"));
    }

    @Test
    void 预览计数_0天不查库() {
        when(mapper.selectCount(any())).thenReturn(42L);
        assertEquals(42L, service.countExpired(30));
        assertEquals(0L, service.countExpired(0));
        verify(mapper).selectCount(any());
    }

    @Test
    void 定时规则不是每天固定时间时不给dailyTime() {
        ReflectionTestUtils.setField(service, "cron", "0 0/30 * * * ?");
        assertNull(service.status().get("dailyTime"));
        assertEquals("0 0/30 * * * ?", service.status().get("cron"));
        ReflectionTestUtils.setField(service, "cron", "0 5 23 * * *");
        assertEquals("23:05", service.status().get("dailyTime"));
        ReflectionTestUtils.setField(service, "cron", "0 30 3 * * MON");
        assertNull(service.status().get("dailyTime"));
    }

    @Test
    void 只读取不写库() {
        service.effectiveDays();
        service.status();
        assertEquals(0, rows.size());
        assertEquals(30, AuditRetentionService.MIN_DAYS);
        assertEquals(3650, AuditRetentionService.MAX_DAYS);
    }
}
