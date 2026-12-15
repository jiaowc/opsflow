package com.opsflow;

import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.boot.context.event.ApplicationPreparedEvent;
import org.springframework.boot.logging.DeferredLog;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 打印数据源配置：环境准备时先打一次，配置全部加载后再打一次最终值。
 * <p>
 * config/ 只保留 application.yml：老版本的 application-&lt;dev|test|prod|local&gt;.yml 已不再读取。
 * Spring Boot 会按激活的 profile 自动加载 config/application-&lt;profile&gt;.yml，所以环境准备好后
 * 把这类文件（及其 import 进来的文件）的配置源移除，并对 config/ 下残留的 application-*.yml 逐个打 WARN。
 * 排在 ConfigData 加载之后、日志系统初始化之前，残留文件里的日志级别也不会生效。
 */
public class EarlyDatasourceConfigListener implements ApplicationListener<ApplicationEvent>, Ordered {

    /** ConfigDataEnvironmentPostProcessor 所在监听器是 HIGHEST+10，LoggingApplicationListener 是 HIGHEST+20 */
    static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 15;

    /** 配置源名里的资源文件名，如 Config resource 'file [config/application-prod.yml]' via location ... */
    private static final Pattern PROFILE_CONFIG_SOURCE =
        Pattern.compile("^Config resource .*[\\[/\\\\]application-[^/\\\\\\]]+\\.(ya?ml|properties)\\].*");
    private static final Pattern PROFILE_CONFIG_FILE = Pattern.compile("application-.+\\.(ya?ml|properties)");

    private final DeferredLog log = new DeferredLog();
    private final Path configDir;
    private boolean printedEarly;
    private boolean printedFinal;

    public EarlyDatasourceConfigListener() {
        this(Paths.get("config"));
    }

    EarlyDatasourceConfigListener(Path configDir) {
        this.configDir = configDir;
    }

    @Override
    public void onApplicationEvent(ApplicationEvent event) {
        if (event instanceof ApplicationEnvironmentPreparedEvent) {
            ConfigurableEnvironment environment = ((ApplicationEnvironmentPreparedEvent) event).getEnvironment();
            ignoreLegacyProfileConfig(environment);
            printDatasourceConfig(
                environment,
                "启动早期(profile 文档可能尚未完全合并)",
                false);
            return;
        }
        if (event instanceof ApplicationPreparedEvent) {
            printDatasourceConfig(
                ((ApplicationPreparedEvent) event).getApplicationContext().getEnvironment(),
                "配置加载完成(最终生效)",
                true);
            log.switchTo(EarlyDatasourceConfigListener.class);
        }
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    /** 移除 application-*.yml 的配置源，并提示 config/ 下残留的这类文件 */
    private void ignoreLegacyProfileConfig(ConfigurableEnvironment environment) {
        List<String> removed = new ArrayList<>();
        for (PropertySource<?> source : environment.getPropertySources()) {
            if (PROFILE_CONFIG_SOURCE.matcher(source.getName()).matches()) {
                removed.add(source.getName());
            }
        }
        for (String name : removed) {
            environment.getPropertySources().remove(name);
        }
        for (String file : leftoverConfigFiles()) {
            log.warn("[OpsFlow] 检测到 " + configDir.resolve(file) + "：已不再读取，请改用环境变量或写进 application.yml");
        }
    }

    private List<String> leftoverConfigFiles() {
        List<String> files = new ArrayList<>();
        if (!Files.isDirectory(configDir)) {
            return files;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(configDir)) {
            for (Path path : stream) {
                String name = path.getFileName().toString();
                if (Files.isRegularFile(path) && PROFILE_CONFIG_FILE.matcher(name).matches()) {
                    files.add(name);
                }
            }
        } catch (IOException e) {
            log.warn("[OpsFlow] 检查 " + configDir + " 下残留配置文件失败: " + e.getMessage());
        }
        files.sort(null);
        return files;
    }

    private void printDatasourceConfig(ConfigurableEnvironment environment, String stage, boolean finalStage) {
        if (finalStage) {
            if (printedFinal) {
                return;
            }
            printedFinal = true;
        } else {
            if (printedEarly) {
                return;
            }
            printedEarly = true;
        }

        String[] activeProfiles = environment.getActiveProfiles();
        String activeProfileText = activeProfiles.length == 0 ? "(default)" : Arrays.toString(activeProfiles);
        String configuredActive = maskText(environment.getProperty("spring.profiles.active"));
        String url = maskJdbcUrl(environment.getProperty("spring.datasource.url"));
        String username = maskText(environment.getProperty("spring.datasource.username"));
        String driver = maskText(environment.getProperty("spring.datasource.driver-class-name"));
        String configFiles = resolveConfigFiles();

        String line1 = "[OpsFlow] " + stage + ": activeProfiles=" + activeProfileText
            + ", spring.profiles.active=" + configuredActive;
        String line2 = "[OpsFlow] " + stage + " 数据库配置: url=" + url
            + ", username=" + username
            + ", driver=" + driver;
        String line3 = "[OpsFlow] 可见配置文件: " + configFiles;

        System.out.println(line1);
        System.out.println(line2);
        System.out.println(line3);

        log.info(line1);
        log.info(line2);
        log.info(line3);
    }

    private String resolveConfigFiles() {
        try {
            PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
            StringBuilder sb = new StringBuilder();
            for (String pattern : new String[]{
                "classpath*:/application.yml",
                "classpath*:/application-*.yml",
                "classpath*:/application.properties",
                "file:./config/application.yml"
            }) {
                Resource[] resources = resolver.getResources(pattern);
                for (Resource resource : resources) {
                    if (!resource.exists()) {
                        continue;
                    }
                    if (sb.length() > 0) {
                        sb.append(", ");
                    }
                    try {
                        sb.append(resource.getURL());
                    } catch (Exception e) {
                        sb.append(resource.getDescription());
                    }
                }
            }
            return sb.length() == 0 ? "(none)" : sb.toString();
        } catch (Exception e) {
            return "resolve-failed: " + e.getMessage();
        }
    }

    private String maskJdbcUrl(String url) {
        if (url == null || url.trim().isEmpty()) {
            return "(empty)";
        }
        int questionMark = url.indexOf('?');
        if (questionMark < 0) {
            return url;
        }
        return url.substring(0, questionMark) + "?...";
    }

    private String maskText(String value) {
        return value == null || value.trim().isEmpty() ? "(empty)" : value.trim();
    }
}
