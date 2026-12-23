package com.opsflow.web.exception;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 不存在的地址（没有对应接口，也没有对应静态文件）返回 404，交给 /error 输出（接口是 JSON，页面是中文错误页），
 * Spring 6.1 起这种情况会抛 NoResourceFoundException，不能被兜底的
 * {@code @ExceptionHandler(Exception.class)} 当成 500。
 */
@SpringBootTest(classes = NoResourceFoundTest.TestApp.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                // 和线上一样读部署目录的配置（静态资源位置等；测试在 core/ 下运行）；库不连接，迁移不执行
                "spring.config.location=file:../config/application.yml",
                "spring.flyway.enabled=false",
                "opsflow.db.migrate-on-startup=false"
        })
@AutoConfigureMockMvc
class NoResourceFoundTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import(GlobalExceptionHandler.class)
    static class TestApp {
    }

    @Autowired
    private MockMvc mvc;

    @Test
    void unknownApiPathIs404() throws Exception {
        mvc.perform(get("/api/no-such-api")).andExpect(status().isNotFound());
        mvc.perform(post("/api/no-such-api")).andExpect(status().isNotFound());
    }

    @Test
    void missingFaviconIs404() throws Exception {
        mvc.perform(get("/favicon.ico")).andExpect(status().isNotFound());
    }

    @Test
    void unknownPageIs404() throws Exception {
        mvc.perform(get("/no-such-page")).andExpect(status().isNotFound());
    }
}
