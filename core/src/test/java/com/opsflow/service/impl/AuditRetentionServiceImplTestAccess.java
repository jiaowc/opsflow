package com.opsflow.service.impl;

import com.opsflow.dao.mapper.AuditLogMapper;

import java.util.Map;

/** 给其他包的测试装配一个用内存配置的 AuditRetentionServiceImpl */
public final class AuditRetentionServiceImplTestAccess {

    private AuditRetentionServiceImplTestAccess() {
    }

    public static AuditRetentionServiceImpl service(Map<String, String> rows, AuditLogMapper mapper, int configDays) {
        return AuditRetentionServiceImplTest.service(AuditRetentionServiceImplTest.inMemoryConfig(rows), mapper, configDays);
    }
}
