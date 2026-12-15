package com.opsflow.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V4：服务加「构建产物」列；内置「后端构建」（id=2）改成平台收集产物，只在用户没改过时才换。
 */
class ServiceArtifactPathMigrationTest {

    private static final String QUOTED = "'(" + MigrationSqlPatterns.QUOTED_BODY + ")'";

    private static String read(String name) throws Exception {
        return StreamUtils.copyToString(new ClassPathResource("db/migration/" + name).getInputStream(),
                StandardCharsets.UTF_8);
    }

    private static String v2BackendBuildContent() throws Exception {
        Matcher m = Pattern.compile("VALUES \\(2,'后端构建','build','ci'," + QUOTED + "," + QUOTED + ",")
                .matcher(read("V2__default_data.sql"));
        assertTrue(m.find(), "V2 里找不到内置「后端构建」");
        return m.group(2);
    }

    @Test
    void addsNullableArtifactPathColumnToService() throws Exception {
        String sql = read("V4__service_artifact_path.sql");
        assertTrue(Pattern.compile("ALTER TABLE `service`\\s+ADD COLUMN `artifact_path` varchar\\(300\\)[^;]*DEFAULT NULL")
                .matcher(sql).find(), sql);
    }

    @Test
    void replacesTheBuiltInBackendBuildOnlyWhenUnchanged() throws Exception {
        String sql = read("V4__service_artifact_path.sql");
        Matcher update = Pattern.compile("UPDATE `pipeline_step_def` SET `content_config` = " + QUOTED
                + ",\\s*`description` = " + QUOTED + "\\s*WHERE `id` = 2 AND `content_config` = " + QUOTED + ";")
                .matcher(sql);
        assertTrue(update.find(), "应有带条件的 UPDATE: " + sql);
        String newContent = update.group(1);
        assertTrue(newContent.contains("collectArtifact") && newContent.contains("target/app.jar"), newContent);
        assertFalse(newContent.contains("sort -nr"), "不再按大小挑 jar");
        assertTrue(update.group(3).equals(v2BackendBuildContent()),
                "WHERE 条件要与 V2 的原值逐字相同，用户改过的不覆盖");
    }
}
