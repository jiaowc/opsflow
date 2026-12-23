package com.opsflow.web.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 接口地址结尾多一个斜杠（/api/xxx/）时和不带斜杠一样处理：
 * 能匹配到接口，拦截器的放行名单也照样生效。Spring 6 起默认不再这样匹配，Spring 7 删除了这个开关。
 */
@SpringBootTest(classes = TrailingSlashCompatTest.TestApp.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                // 和线上一样读部署目录的配置（测试在 core/ 下运行）；库不连接，迁移不执行
                "spring.config.location=file:../config/application.yml",
                "spring.flyway.enabled=false",
                "opsflow.db.migrate-on-startup=false"
        })
@AutoConfigureMockMvc
class TrailingSlashCompatTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import({TrailingSlashCompatConfig.class, PingController.class, LoginGuard.class})
    static class TestApp {
    }

    @RestController
    static class PingController {
        @GetMapping("/api/compat/ping")
        public String ping() {
            return "pong";
        }

        @PostMapping("/api/compat/open")
        public String open() {
            return "opened";
        }

        @GetMapping("/")
        public String root() {
            return "root";
        }
    }

    /** 模拟登录拦截：/api/** 都要登录，放行名单里的 /api/compat/open 除外（和 WebMvcConfig 的写法相同） */
    static class LoginGuard implements WebMvcConfigurer {
        @Override
        public void addInterceptors(InterceptorRegistry registry) {
            registry.addInterceptor(new HandlerInterceptor() {
                @Override
                public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                    if (request.getHeader("X-Login") == null) {
                        response.setStatus(401);
                        return false;
                    }
                    return true;
                }
            }).addPathPatterns("/api/**").excludePathPatterns("/api/compat/open");
        }
    }

    @Autowired
    private MockMvc mvc;

    @Test
    void trailingSlashStillMatchesApi() throws Exception {
        mvc.perform(get("/api/compat/ping").header("X-Login", "1"))
                .andExpect(status().isOk()).andExpect(content().string("pong"));
        mvc.perform(get("/api/compat/ping/").header("X-Login", "1"))
                .andExpect(status().isOk()).andExpect(content().string("pong"));
    }

    @Test
    void trailingSlashStillHitsInterceptorExclusions() throws Exception {
        mvc.perform(post("/api/compat/open/")).andExpect(status().isOk()).andExpect(content().string("opened"));
    }

    @Test
    void trailingSlashDoesNotBypassLogin() throws Exception {
        mvc.perform(get("/api/compat/ping/")).andExpect(status().isUnauthorized());
    }

    @Test
    void rootPathUnchanged() throws Exception {
        mvc.perform(get("/")).andExpect(status().isOk()).andExpect(content().string("root"));
    }
}
