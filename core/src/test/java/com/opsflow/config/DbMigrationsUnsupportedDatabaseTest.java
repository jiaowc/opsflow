package com.opsflow.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 迁移从 V1 初始表结构 + V2 默认数据开始。旧版本建的库、以及没有迁移历史的库都不能直接用，
 * 启动和命令行迁移要用中文说清楚原因，而不是抛 Flyway 的英文校验错误或把旧库误当成新库。
 */
class DbMigrationsUnsupportedDatabaseTest {

    @Test
    void emptyDatabaseIsFine() {
        assertNull(DbMigrations.unsupportedDatabaseReason(false, 0, 0, null));
    }

    @Test
    void databaseCreatedByThisVersionIsFine() {
        assertNull(DbMigrations.unsupportedDatabaseReason(true, 2, 34, DbMigrations.INITIAL_SCHEMA_DESCRIPTION));
    }

    @Test
    void emptyHistoryTableIsFine() {
        // Flyway 建好历史表后第一个版本就失败时，表在但没有成功记录
        assertNull(DbMigrations.unsupportedDatabaseReason(true, 0, 0, null));
    }

    @Test
    void oldVersionDatabaseIsRejectedWithFreshInstallHint() {
        // 旧版本的 V1 描述是 baseline schema
        String reason = DbMigrations.unsupportedDatabaseReason(true, 19, 33, "baseline schema");
        assertNotNull(reason);
        assertTrue(reason.contains("旧版本"), reason);
        assertTrue(reason.contains("全新安装"), reason);
    }

    @Test
    void oldVersionBaselinedDatabaseWithoutV1RowIsRejected() {
        // 旧版本给没有迁移历史的库打过基线：历史里只有版本 2 的基线记录，没有版本 1
        String reason = DbMigrations.unsupportedDatabaseReason(true, 5, 28, null);
        assertNotNull(reason);
        assertTrue(reason.contains("旧版本"), reason);
    }

    @Test
    void tablesWithoutHistoryAreRejected() {
        String reason = DbMigrations.unsupportedDatabaseReason(false, 0, 28, null);
        assertNotNull(reason);
        assertTrue(reason.contains("空库"), reason);
    }
}
