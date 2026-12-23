package com.opsflow.web.audit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 打开「组件」页签会自动批量检测连通性：只读、不改配置，不记审计；单个组件手动点「检测」照常记 */
class AuditComponentBatchTestTest {

    @Test
    void 批量检测组件不记审计() {
        assertFalse(AuditActionResolver.shouldAudit("POST", "/api/component/test/batch"));
    }

    @Test
    void 单个组件手动检测仍然记审计() {
        assertTrue(AuditActionResolver.shouldAudit("POST", "/api/component/7/test"));
    }
}
