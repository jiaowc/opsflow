package com.opsflow.config;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * 脚本用 {@code java -cp opsflow.jar -Dloader.main=...DbMigrateCli <启动器类>} 单独跑数据库迁移
 * （体验镜像首次启动建表、scripts/database/migrate.sh）。启动器类名随 Spring Boot 版本变过
 * （3.2 起移到 org.springframework.boot.loader.launch），写错了迁移程序起不来。
 * 这里核对脚本里给当前 jar 用的类名在当前 Spring Boot 的启动器里存在。
 */
class DbMigrateLauncherTest {

    private static final Pattern LAUNCHER = Pattern.compile("org\\.springframework\\.boot\\.loader\\.[A-Za-z.]*PropertiesLauncher");

    /** 给当前版本 jar 用的类名：脚本里第一个出现的（migrate.sh 后面还有兼容旧 jar 的类名） */
    private static String launcherIn(String script) throws Exception {
        Path file = Paths.get("..", script);
        Matcher m = LAUNCHER.matcher(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
        List<String> found = new ArrayList<>();
        while (m.find()) {
            found.add(m.group());
        }
        assertFalse(found.isEmpty(), script + " 里没找到 PropertiesLauncher");
        return found.get(0);
    }

    @Test
    void allinoneEntrypointUsesExistingLauncher() throws Exception {
        String name = launcherIn("scripts/docker/allinone/entrypoint.sh");
        assertDoesNotThrow(() -> Class.forName(name), "体验镜像入口脚本里的启动器类不存在：" + name);
    }

    @Test
    void migrateScriptUsesExistingLauncher() throws Exception {
        String name = launcherIn("scripts/database/migrate.sh");
        assertDoesNotThrow(() -> Class.forName(name), "scripts/database/migrate.sh 里的启动器类不存在：" + name);
    }
}
