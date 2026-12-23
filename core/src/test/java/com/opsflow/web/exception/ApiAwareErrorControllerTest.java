package com.opsflow.web.exception;

import tools.jackson.databind.json.JsonMapper;
import com.opsflow.web.assets.StaticAssetVersions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.web.ErrorProperties;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import jakarta.servlet.RequestDispatcher;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Collections;

import static org.hamcrest.Matchers.matchesPattern;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 经 /error 输出的错误（不存在的接口和页面、过滤器和容器层面的错误）：
 * 接口路径（/api/**）不论 Accept 都返回 JSON；其他路径的浏览器请求返回中文错误页，
 * 不是 Spring Boot 的英文 Whitelabel 页，也不回显路径和异常原文。
 * 用 requestAttr 模拟 Tomcat 把 sendError 转发到 /error 时带的属性。
 */
class ApiAwareErrorControllerTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        // 与 config/application.yml 的 spring.jackson.date-format 一致：确认 JSON 用的是注入的 ObjectMapper
        JsonMapper objectMapper = JsonMapper.builder().defaultDateFormat(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss")).build();
        mvc = MockMvcBuilders.standaloneSetup(new ApiAwareErrorController(
                        new ApiErrorAttributes(), new ErrorProperties(), Collections.emptyList(), objectMapper,
                        new StaticAssetVersions()))
                .build();
    }

    private static MockHttpServletRequestBuilder forwarded(int status, String uri, String accept) {
        return get("/error").header("Accept", accept)
                .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, status)
                .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, uri);
    }

    private String html(MockHttpServletRequestBuilder request, int expectedStatus) throws Exception {
        MvcResult result = mvc.perform(request).andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(expectedStatus, result.getResponse().getStatus(), body);
        assertTrue(String.valueOf(result.getResponse().getContentType()).startsWith("text/html"),
                "应返回 HTML: " + result.getResponse().getContentType());
        assertFalse(body.contains("Whitelabel"), "不应是 Whitelabel 页: " + body);
        return body;
    }

    // ---------- /api/** 一律 JSON ----------

    @Test
    void apiNotFoundFromBrowserIsJson() throws Exception {
        mvc.perform(forwarded(404, "/api/no-such", "text/html,application/xhtml+xml,*/*;q=0.8"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error").value("资源不存在"))
                .andExpect(jsonPath("$.message").value("接口或资源不存在: /api/no-such"))
                .andExpect(jsonPath("$.path").value("/api/no-such"))
                .andExpect(jsonPath("$.timestamp", matchesPattern("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}")));
    }

    @Test
    void apiNotFoundWithXmlAcceptIsJson() throws Exception {
        mvc.perform(forwarded(404, "/api/no-such", "application/xml"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error").value("资源不存在"));
    }

    @Test
    void apiErrorWithJsonAcceptUnchanged() throws Exception {
        mvc.perform(forwarded(404, "/api/no-such", "application/json"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.message").value("接口或资源不存在: /api/no-such"));
    }

    // ---------- 其他路径：中文错误页 ----------

    @Test
    void pageNotFoundShowsChineseErrorPage() throws Exception {
        String body = html(forwarded(404, "/no-such.html", "text/html"), 404);
        assertTrue(body.contains("页面不存在"), body);
        assertTrue(body.contains("data-status=\"404\""), body);
        assertTrue(body.contains("data-kind=\"404\""), body);
        assertTrue(body.contains("href=\"/statistics\""), "应有返回工作台链接: " + body);
        assertTrue(body.contains("/js/i18n/i18n.js") && body.contains("/js/error-page.js"), body);
        assertFalse(body.contains("/no-such.html"), "不回显请求路径: " + body);
    }

    @Test
    void otherClientErrorShowsCategory() throws Exception {
        String body = html(forwarded(403, "/some/page", "text/html"), 403);
        assertTrue(body.contains("无权限"), body);
        assertTrue(body.contains("data-status=\"403\""), body);
        assertTrue(body.contains("data-kind=\"4xx\""), body);
    }

    @Test
    void serverErrorDoesNotLeakException() throws Exception {
        String body = html(forwarded(500, "/some/page", "text/html")
                .requestAttr(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("select * from secret_table"))
                .requestAttr(RequestDispatcher.ERROR_MESSAGE, "select * from secret_table"), 500);
        assertTrue(body.contains("服务器错误"), body);
        assertTrue(body.contains("data-kind=\"5xx\""), body);
        assertFalse(body.contains("secret_table"), "不回显异常原文: " + body);
    }

    @Test
    void pathIsNeverEchoed() throws Exception {
        String body = html(forwarded(404, "/<script>alert(1)</script>", "text/html"), 404);
        assertFalse(body.contains("alert(1)"), body);
    }

    @Test
    void directAccessToErrorIsNotFoundPage() throws Exception {
        String body = html(get("/error").header("Accept", "text/html"), 404);
        assertTrue(body.contains("页面不存在"), body);
    }

    /** 错误页引用的样式和脚本要和主页面一样带 ?v=，才能长期缓存、回退版本时不拿到旧缓存 */
    @Test
    void errorPageAssetsAreVersioned() throws Exception {
        String body = html(forwarded(404, "/no-such.html", "text/html"), 404);
        assertTrue(body.matches("(?s).*href=\"/css/style\\.css\\?v=[0-9a-f]{10}\".*"), body);
        assertTrue(body.matches("(?s).*src=\"/js/i18n/i18n\\.js\\?v=[0-9a-f]{10}\".*"), body);
        assertTrue(body.matches("(?s).*src=\"/js/error-page\\.js\\?v=[0-9a-f]{10}\".*"), body);
    }

    @Test
    void pageIsNotCached() throws Exception {
        MvcResult result = mvc.perform(forwarded(404, "/no-such.html", "text/html")).andReturn();
        assertEquals("no-store", result.getResponse().getHeader("Cache-Control"));
    }
}
