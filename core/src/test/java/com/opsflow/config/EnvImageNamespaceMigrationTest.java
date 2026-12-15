package com.opsflow.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V5：环境加「镜像命名空间」列，只加列不改数据 */
class EnvImageNamespaceMigrationTest {

    @Test
    void addsNullableImageNamespaceColumnToEnv() throws Exception {
        String sql = StreamUtils.copyToString(new ClassPathResource("db/migration/V5__env_image_namespace.sql").getInputStream(),
                StandardCharsets.UTF_8);
        assertTrue(Pattern.compile("ALTER TABLE `env`\\s+ADD COLUMN `image_namespace` varchar\\(255\\)[^;]*DEFAULT NULL")
                .matcher(sql).find(), sql);
        assertFalse(Pattern.compile("(?m)^(UPDATE|DELETE|INSERT)\\b").matcher(sql).find(), "只加列，不改已有数据");
    }
}
