package com.opsflow.web.exception;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.web.ErrorProperties;
import org.springframework.boot.autoconfigure.web.servlet.error.BasicErrorController;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.servlet.RequestDispatcher;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 经 /error 输出的错误（主要是 404）：保留 Boot 默认的 timestamp/status/path，
 * error 换成中文类别并补 message；不回显异常原文。
 * 用 Boot 自带的 BasicErrorController 模拟 Tomcat 把 sendError 转发到 /error 的过程。
 */
class ApiErrorAttributesTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new BasicErrorController(new ApiErrorAttributes(), new ErrorProperties()))
                .build();
    }

    @Test
    void notFoundHasChineseErrorAndMessageAndKeepsDefaultFields() throws Exception {
        mvc.perform(get("/error").accept(MediaType.APPLICATION_JSON)
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 404)
                        .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/api/no-such"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("资源不存在"))
                .andExpect(jsonPath("$.message").value("接口或资源不存在: /api/no-such"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.path").value("/api/no-such"))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void serverErrorUsesGenericMessageWithoutExceptionText() throws Exception {
        mvc.perform(get("/error").accept(MediaType.APPLICATION_JSON)
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 500)
                        .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/api/x")
                        .requestAttr(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("select * from secret_table"))
                        .requestAttr(RequestDispatcher.ERROR_MESSAGE, "select * from secret_table"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("服务器错误"))
                .andExpect(jsonPath("$.message").value("服务器内部错误，请稍后重试或联系管理员"))
                .andExpect(content().string(not(containsString("secret_table"))));
    }

    @Test
    void otherClientErrorHasChineseCategory() throws Exception {
        mvc.perform(get("/error").accept(MediaType.APPLICATION_JSON)
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 400)
                        .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/api/x"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("参数错误"))
                .andExpect(jsonPath("$.message").value("请求格式不正确"));
    }
}
