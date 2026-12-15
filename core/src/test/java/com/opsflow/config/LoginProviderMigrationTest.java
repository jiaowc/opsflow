package com.opsflow.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V6：外部登录身份源表 login_provider；外部用户 ID 放宽到 255。只建表、改字段长度，不改已有数据 */
class LoginProviderMigrationTest {

    private static String sql() throws Exception {
        return StreamUtils.copyToString(new ClassPathResource("db/migration/V6__login_provider.sql").getInputStream(),
                StandardCharsets.UTF_8);
    }

    @Test
    void createsLoginProviderTableWithUniqueTypeAndCode() throws Exception {
        String sql = sql();
        assertTrue(sql.contains("CREATE TABLE `login_provider`"), sql);
        for (String column : new String[]{"`type` varchar(16)", "`code` varchar(24)", "`name` varchar(64)",
                "`enabled` tinyint", "`sort_order` int", "`config` text"}) {
            assertTrue(sql.contains(column), "缺少列 " + column);
        }
        assertTrue(Pattern.compile("UNIQUE KEY `uk_login_provider_code` \\(`type`,\\s*`code`\\)").matcher(sql).find(), sql);
        assertTrue(sql.contains("COLLATE=utf8mb4_unicode_ci"), "表要声明项目统一的排序规则");
    }

    @Test
    void widensExternalSubjectTo255KeepingBinaryCollation() throws Exception {
        String sql = sql();
        assertTrue(Pattern.compile("ALTER TABLE `user_external_identity`\\s+MODIFY `subject` varchar\\(255\\)"
                + " CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL").matcher(sql).find(), sql);
    }

    @Test
    void doesNotTouchExistingData() throws Exception {
        assertFalse(Pattern.compile("(?m)^\\s*(UPDATE|DELETE|INSERT|DROP)\\b").matcher(sql()).find(), "只建表、放宽字段，不改已有数据");
    }
}
