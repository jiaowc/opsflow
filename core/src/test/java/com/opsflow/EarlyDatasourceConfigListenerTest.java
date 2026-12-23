package com.opsflow;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * config/ 只保留 application.yml：残留的 application-&lt;dev|test|prod|local&gt;.yml 不再读取，启动时打 WARN 提示。
 * 用仓库里真实的 config/application.yml 起一个最小 SpringApplication（不连库、不起 Web）。
 */
@ExtendWith(OutputCaptureExtension.class)
class EarlyDatasourceConfigListenerTest {

    @Configuration
    static class Empty {
    }

    @TempDir
    Path tmp;

    private Path prepareConfigDir() throws IOException {
        Path configDir = Files.createDirectories(tmp.resolve("config"));
        Files.copy(repoApplicationYml(), configDir.resolve("application.yml"));
        return configDir;
    }

    private static Path repoApplicationYml() {
        for (String candidate : new String[]{"../config/application.yml", "config/application.yml"}) {
            Path path = Paths.get(candidate);
            if (Files.isRegularFile(path)) {
                return path;
            }
        }
        throw new IllegalStateException("找不到仓库的 config/application.yml");
    }

    private static void write(Path file, String content) throws IOException {
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));
    }

    private ConfigurableApplicationContext run(Path configDir, String... profiles) {
        SpringApplication application = new SpringApplication(Empty.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.addListeners(new EarlyDatasourceConfigListener(configDir));
        String[] args = new String[]{
            "--spring.config.location=optional:file:" + configDir.toAbsolutePath() + "/",
            "--spring.profiles.active=" + String.join(",", profiles)
        };
        return application.run(profiles.length == 0 ? new String[]{args[0]} : args);
    }

    @Test
    void 残留的_application_local_yml_启动时打WARN且不读取(CapturedOutput output) throws IOException {
        Path configDir = prepareConfigDir();
        write(configDir.resolve("application-local.yml"),
            "DB_PASSWORD: \"leftover\"\nopsflow:\n  webhook:\n    secret: leftover-local\n");

        try (ConfigurableApplicationContext context = run(configDir)) {
            ConfigurableEnvironment env = context.getEnvironment();
            assertNull(env.getProperty("DB_PASSWORD"), "不应再读取 application-local.yml");
            assertEquals("", env.getProperty("opsflow.webhook.secret"));
        }
        String out = output.getAll();
        assertTrue(out.contains("WARN"), out);
        assertTrue(out.contains("application-local.yml"), out);
        assertTrue(out.contains("已不再读取，请改用环境变量或写进 application.yml"), out);
    }

    @Test
    void 激活prod时仍读application_yml_不读残留的prod和local文件(CapturedOutput output) throws IOException {
        Path configDir = prepareConfigDir();
        Path local = configDir.resolve("application-local.yml");
        write(local, "DB_PASSWORD: \"leftover\"\nopsflow:\n  webhook:\n    secret: leftover-local\n");
        // 老版本的 application-prod.yml 会 import application-local.yml，这里写绝对路径模拟同样的效果
        write(configDir.resolve("application-prod.yml"),
            "spring:\n  config:\n    import: \"optional:file:" + local.toAbsolutePath() + "\"\n"
                + "  datasource:\n    username: leftover-prod\n"
                + "server:\n  port: 18081\n"
                + "logging:\n  level:\n    com.opsflow: DEBUG\n");

        try (ConfigurableApplicationContext context = run(configDir, "prod")) {
            ConfigurableEnvironment env = context.getEnvironment();
            assertEquals("prod", String.join(",", env.getActiveProfiles()));
            assertEquals("8080", env.getProperty("server.port"), "application.yml 应正常读取，残留 prod 文件不应生效");
            assertEquals("root", env.getProperty("spring.datasource.username"));
            assertEquals("INFO", env.getProperty("logging.level.com.opsflow"));
            assertNull(env.getProperty("DB_PASSWORD"), "残留 prod 文件 import 的 application-local.yml 也不应生效");
            assertEquals("", env.getProperty("opsflow.webhook.secret"));
        }
        String out = output.getAll();
        assertTrue(out.contains("application-prod.yml"), out);
        assertTrue(out.contains("application-local.yml"), out);
    }

    @Test
    void 只有application_yml时不打WARN(CapturedOutput output) throws IOException {
        Path configDir = prepareConfigDir();
        try (ConfigurableApplicationContext context = run(configDir, "prod")) {
            assertEquals("8080", context.getEnvironment().getProperty("server.port"));
        }
        assertFalse(output.getAll().contains("已不再读取"), output.getAll());
    }

    @Test
    void 仓库的application_yml不再import其他配置文件() throws IOException {
        String yml = new String(Files.readAllBytes(repoApplicationYml()), StandardCharsets.UTF_8);
        assertFalse(yml.contains("import:"), "application.yml 不应再 import 其他配置文件");
        assertFalse(yml.contains("application-local.yml"), "application.yml 不应再提到 application-local.yml");
    }
}
