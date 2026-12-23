package com.opsflow.config;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 程序内置的配置默认值，优先级最低：部署目录的 config/application.yml、环境变量、启动参数里写了同名键时以它们为准。
 * <p>
 * 放在代码里而不是 jar 内的 application.yml：jar 包方式用 {@code --spring.config.location} 只读部署目录那一份，
 * 而升级时用户保留的是自己的旧文件，新加的键不会出现在里面。经 META-INF/spring.factories 注册，社区版、企业版和测试都生效。
 * </p>
 * <ul>
 *   <li>{@code spring.jackson.use-jackson2-defaults=true}：Spring Boot 4 的接口 JSON 改用 Jackson 3，
 *       这一项让它沿用 Boot 2.x 时 Jackson 2 的默认行为（日期写成字符串而不是时间戳、未知字段不报错等），
 *       接口输出保持不变（由接口 JSON 快照测试保证）。</li>
 *   <li>{@code logging.pattern.dateformat}、{@code logging.include-application-name=false}：固定日志行格式
 *       （时间 {@code 2026-01-02 03:04:05.120}，不带应用名）。Spring Boot 默认是 ISO 时间并在每行加 {@code [opsflow]}，
 *       改了这两项，按现在的格式解析日志的采集规则会失效。</li>
 * </ul>
 */
public class OpsflowDefaultProperties implements EnvironmentPostProcessor, Ordered {

    static final String SOURCE_NAME = "opsflowDefaultProperties";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (environment.getPropertySources().contains(SOURCE_NAME)) {
            return;
        }
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("spring.jackson.use-jackson2-defaults", "true");
        defaults.put("logging.pattern.dateformat", "yyyy-MM-dd HH:mm:ss.SSS");
        defaults.put("logging.include-application-name", "false");
        environment.getPropertySources().addLast(new MapPropertySource(SOURCE_NAME, defaults));
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
