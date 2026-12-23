package com.opsflow.config;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.configuration.FluentConfiguration;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * 数据库迁移（Flyway）的统一入口：应用启动（{@link DatabaseMigrationConfig}）和命令行
 * （{@link DbMigrateCli}）共用同一份配置和同一套检查，避免两边行为不一致。
 * <p>
 * 版本文件在 {@code classpath:db/migration}：V1 初始表结构、V2 默认数据，之后每个变更一个新版本，只执行一次。
 * 旧版本创建的库、没有迁移历史的库都不能直接使用，只支持空库全新安装后逐版升级。
 * </p>
 */
public final class DbMigrations {

    /**
     * V1 版本文件（V1__base_schema.sql）在迁移历史里的描述，用来识别旧版本创建的库。
     * 旧版本用过 "baseline schema" 和 "initial schema"；重写 V1 时要一起换成没用过的描述，
     * 否则旧库会通过检查，再报 Flyway 的英文校验错误。
     */
    public static final String INITIAL_SCHEMA_DESCRIPTION = "base schema";

    private DbMigrations() {
    }

    /**
     * 不能直接使用的库给出原因，能用返回 null。
     *
     * @param historyExists    迁移历史表是否存在
     * @param historyRows      迁移历史表的行数（不存在时为 0）
     * @param businessTables   除迁移历史表外的表数
     * @param appliedV1Description 迁移历史里版本 1 的描述，没有这条记录时为 null
     */
    static String unsupportedDatabaseReason(boolean historyExists, int historyRows, int businessTables,
                                            String appliedV1Description) {
        if (!historyExists || historyRows == 0) {
            if (businessTables == 0) {
                return null;
            }
            return "这个数据库里已经有 " + businessTables + " 张表，但没有 OpsFlow 的迁移记录，不能直接使用。"
                    + "请用空库全新安装（新建一个空库，或备份后清空这个库），再启动应用";
        }
        if (INITIAL_SCHEMA_DESCRIPTION.equals(appliedV1Description)) {
            return null;
        }
        return "这个数据库由 OpsFlow 旧版本创建，不能直接使用。"
                + "请用空库全新安装（新建一个空库，或备份后清空这个库），在界面上重新录入配置";
    }

    /** 不能直接使用的库（旧版本建的库、有表但没有迁移历史的库）在执行或检查迁移前直接拒绝 */
    public static void assertSupportedDatabase(Flyway flyway) {
        boolean historyExists = historyTableExists(flyway);
        String table = flyway.getConfiguration().getTable();
        int historyRows = historyExists ? queryInt(flyway, "SELECT COUNT(*) FROM `" + table + "`") : 0;
        String v1 = historyExists && historyRows > 0
                ? queryString(flyway, "SELECT `description` FROM `" + table + "` WHERE `version` = '1' AND `success` = 1")
                : null;
        String reason = unsupportedDatabaseReason(historyExists, historyRows, businessTableCount(flyway), v1);
        if (reason != null) {
            throw new IllegalStateException(reason);
        }
    }

    public static Flyway flyway(DataSource dataSource) {
        return configure(Flyway.configure().dataSource(dataSource)).load();
    }

    public static Flyway flyway(String url, String username, String password) {
        return configure(Flyway.configure().dataSource(url, username, password)).load();
    }

    private static FluentConfiguration configure(FluentConfiguration configuration) {
        return configuration
                .locations("classpath:db/migration")
                // 默认模版、步骤配置里有大量 ${serviceName} 这类平台变量，不能被 Flyway 当成它自己的占位符
                .placeholderReplacement(false)
                // 版本文件一旦发布就不该再改；被改过时启动报错，而不是静默继续
                .validateOnMigrate(true);
    }

    /**
     * 执行迁移，或只检查。
     *
     * @param migrate true：执行所有未执行的版本；false：不改库，有未执行的版本就抛异常
     * @return 本次执行（或待执行）的版本号
     */
    public static List<String> migrateOrVerify(Flyway flyway, boolean migrate) {
        assertSupportedDatabase(flyway);
        assertNoFailedMigration(flyway);
        List<String> pending = pendingVersions(flyway);
        if (!migrate) {
            if (!pending.isEmpty()) {
                throw new IllegalStateException("数据库有未执行的迁移 " + pending
                        + "，而自动迁移已关闭（OPSFLOW_DB_MIGRATE=false）。"
                        + "请先执行 bash scripts/database/migrate.sh，再启动应用");
            }
            return pending;
        }
        flyway.migrate();
        return pending;
    }

    /**
     * 上一次迁移执行到一半失败时（MySQL 的表结构变更不能回滚），历史表里会留下一条失败记录，
     * Flyway 在它被清掉之前拒绝继续。这里提前给出可操作的提示，而不是让使用者去读 Flyway 的英文报错。
     */
    static void assertNoFailedMigration(Flyway flyway) {
        List<String> failed = failedVersions(flyway);
        if (!failed.isEmpty()) {
            throw new IllegalStateException("上一次数据库迁移执行失败，停在 " + failed + "。"
                    + "请先处理导致失败的原因（见当时的报错和对应版本文件开头的说明），"
                    + "然后执行 bash scripts/database/migrate.sh --repair 清除失败记录，再重新启动或执行迁移");
        }
    }

    /** 执行失败、尚未修复的版本 */
    public static List<String> failedVersions(Flyway flyway) {
        List<String> versions = new ArrayList<>();
        if (!historyTableExists(flyway)) {
            return versions;
        }
        for (MigrationInfo info : flyway.info().all()) {
            if (info.getState() != null && info.getState().isFailed() && info.getVersion() != null) {
                versions.add(info.getVersion().getVersion() + " " + info.getDescription());
            }
        }
        return versions;
    }

    /**
     * 清除历史表里的失败记录，之后可以重新执行那个版本。
     * 只在确认导致失败的原因已处理、且失败的版本没有留下做了一半的改动时使用。
     *
     * @return 被清除的失败版本
     */
    public static List<String> repair(Flyway flyway) {
        List<String> failed = failedVersions(flyway);
        flyway.repair();
        return failed;
    }

    /** 尚未执行的版本号 */
    public static List<String> pendingVersions(Flyway flyway) {
        List<String> versions = new ArrayList<>();
        for (MigrationInfo info : flyway.info().pending()) {
            if (info.getVersion() != null) {
                versions.add(info.getVersion().getVersion() + " " + info.getDescription());
            }
        }
        return versions;
    }

    private static boolean historyTableExists(Flyway flyway) {
        return exists(flyway, flyway.getConfiguration().getTable(), null);
    }

    private static int businessTableCount(Flyway flyway) {
        return queryInt(flyway, "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME <> ?",
                flyway.getConfiguration().getTable());
    }

    private static int queryInt(Flyway flyway, String sql, String... params) {
        String value = queryString(flyway, sql, params);
        return value == null ? 0 : Integer.parseInt(value);
    }

    private static String queryString(Flyway flyway, String sql, String... params) {
        try (Connection connection = flyway.getConfiguration().getDataSource().getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                statement.setString(i + 1, params[i]);
            }
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("检查数据库现有表失败: " + e.getMessage(), e);
        }
    }

    private static boolean exists(Flyway flyway, String table, String column) {
        String sql = column == null
                ? "SELECT 1 FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?"
                : "SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = ?";
        try (Connection connection = flyway.getConfiguration().getDataSource().getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, table);
            if (column != null) {
                statement.setString(2, column);
            }
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("检查数据库结构失败: " + e.getMessage(), e);
        }
    }
}
