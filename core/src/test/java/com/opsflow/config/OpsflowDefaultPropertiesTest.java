package com.opsflow.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.UrlResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.boot.EnvironmentPostProcessor;

import java.net.URL;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpsflowDefaultPropertiesTest {

    @Test
    void addsDefaultsWithLowestPrecedence() {
        StandardEnvironment env = new StandardEnvironment();
        new OpsflowDefaultProperties().postProcessEnvironment(env, new SpringApplication());
        assertEquals("true", env.getProperty("spring.jackson.use-jackson2-defaults"));
        assertEquals("yyyy-MM-dd HH:mm:ss.SSS", env.getProperty("logging.pattern.dateformat"));
        assertEquals("false", env.getProperty("logging.include-application-name"));
        assertEquals(OpsflowDefaultProperties.SOURCE_NAME, env.getPropertySources().stream()
                .reduce((a, b) -> b).orElseThrow().getName());
    }

    @Test
    void userConfigWins() {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("user", Map.of(
                "spring.jackson.use-jackson2-defaults", "false",
                "logging.include-application-name", "true")));
        new OpsflowDefaultProperties().postProcessEnvironment(env, new SpringApplication());
        assertEquals("false", env.getProperty("spring.jackson.use-jackson2-defaults"));
        assertEquals("true", env.getProperty("logging.include-application-name"));
    }

    @Test
    void registeredInSpringFactories() throws Exception {
        // 只读注册的类名（Boot 自带的部分实现需要构造参数，不能都实例化）
        boolean found = false;
        for (URL url : Collections.list(getClass().getClassLoader().getResources("META-INF/spring.factories"))) {
            String names = PropertiesLoaderUtils.loadProperties(new UrlResource(url))
                    .getProperty(EnvironmentPostProcessor.class.getName(), "");
            found |= Arrays.asList(names.split("\\s*,\\s*")).contains(OpsflowDefaultProperties.class.getName());
        }
        assertTrue(found);
    }
}
