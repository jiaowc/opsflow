package com.opsflow.config;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 体验镜像的演示数据（scripts/docker/allinone/demo-data.sql）：服务管理里不放示例服务，其余演示数据保留 */
class AllinoneDemoDataTest {

    private static String read() throws Exception {
        return readRepoFile("scripts", "docker", "allinone", "demo-data.sql");
    }

    /** 按仓库相对路径读文件：在 core 模块下执行时上一级是仓库根目录 */
    private static String readRepoFile(String first, String... more) throws Exception {
        Path p = Paths.get("..", first).resolve(Paths.get("", more));
        if (!Files.exists(p)) {
            p = Paths.get(first, more);
        }
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    @Test
    void noExampleServices() throws Exception {
        String sql = read();
        assertFalse(sql.contains("INTO `service`"), "演示数据不应再导入示例服务");
        assertFalse(sql.contains("示例服务"), "说明和项目描述里不应再提示例服务");
    }

    @Test
    void keepsTheRestOfTheDemoData() throws Exception {
        String sql = read();
        for (String table : new String[]{"project", "project_member", "cluster", "env", "component", "build_node", "pipeline_view", "pipeline_view_role"}) {
            assertTrue(sql.contains("INSERT IGNORE INTO `" + table + "`"), "演示数据仍应包含 " + table);
        }
    }

    @Test
    void startupLogAndComposeCommentDoNotMentionServices() throws Exception {
        String entrypoint = readRepoFile("scripts", "docker", "allinone", "entrypoint.sh");
        String compose = readRepoFile("docker-compose.allinone.yml");
        assertFalse(entrypoint.contains("环境、服务"), "启动日志里的演示数据说明不应再提服务");
        assertFalse(compose.contains("环境、服务"), "compose 注释里的演示数据说明不应再提服务");
    }
}
