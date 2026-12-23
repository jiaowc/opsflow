package com.opsflow.web.exception;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.opsflow.common.exception.AccessDeniedException;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.exception.NotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;

/**
 * 请求头 Accept 不含 JSON（xml、纯文本、浏览器的 text/html）时，每一种错误仍返回正确的状态码和
 * {"error","message"} JSON 正文（Content-Type: application/json），处理方法本身不失败
 * （不出现 Spring 的「Failure in @ExceptionHandler」）。Accept 为 application/json 时结果不变。
 */
class GlobalExceptionHandlerAcceptTest {

    @RestController
    static class ProbeController {
        @GetMapping("/api/p/access")
        public String access() { throw new AccessDeniedException("无权限执行此操作"); }

        @GetMapping("/api/p/not-found")
        public String notFound() { throw new NotFoundException("角色不存在"); }

        @GetMapping("/api/p/business")
        public String business() { throw new BusinessException("业务不允许"); }

        @GetMapping("/api/p/illegal-argument")
        public String illegalArgument() { throw new IllegalArgumentException("组件名称不能为空"); }

        @GetMapping("/api/p/duplicate")
        public String duplicate() { throw new DuplicateKeyException("Duplicate entry 'a' for key 'uk_name'"); }

        @GetMapping("/api/p/integrity")
        public String integrity() { throw new DataIntegrityViolationException("Data too long for column 'name'"); }

        @GetMapping("/api/p/param")
        public String param(@RequestParam("name") String name) { return name; }

        @GetMapping("/api/p/type/{id}")
        public String type(@PathVariable("id") Long id) { return String.valueOf(id); }

        @PostMapping(value = "/api/p/body", consumes = MediaType.APPLICATION_JSON_VALUE)
        public Map<String, Object> body(@RequestBody Map<String, Object> body) { return body; }

        @GetMapping("/api/p/map")
        public Map<String, Object> map() { return Collections.singletonMap("ok", true); }

        @PostMapping("/api/p/too-large")
        public String tooLarge() { throw new MaxUploadSizeExceededException(2L * 1024 * 1024); }

        @PostMapping("/api/p/multipart")
        public String multipart() { throw new MultipartException("Failed to parse multipart servlet request"); }

        @GetMapping("/api/p/data-access")
        public String dataAccess() { throw new DataAccessResourceFailureException("Communications link failure"); }

        @GetMapping("/api/p/not-writable")
        public String notWritable() {
            throw new org.springframework.http.converter.HttpMessageNotWritableException("Could not write JSON: boom");
        }

        @GetMapping("/api/p/runtime")
        public String runtime() { throw new IllegalStateException("boom"); }

        @GetMapping("/api/p/checked")
        public String checked() throws Exception { throw new Exception("checked boom"); }

        /** 和静态资源处理器找不到文件时抛的一样（真实请求的触发见 NoResourceFoundTest） */
        @GetMapping("/api/p/no-resource")
        public String noResource() throws Exception {
            throw new NoResourceFoundException(HttpMethod.GET, "/api/p/no-resource", "api/p/no-resource");
        }
    }

    /** 每个处理方法一个触发请求（顺序同 GlobalExceptionHandler） */
    static final class Case {
        final String name;
        final int status;
        final Supplier<MockHttpServletRequestBuilder> request;

        Case(String name, int status, Supplier<MockHttpServletRequestBuilder> request) {
            this.name = name;
            this.status = status;
            this.request = request;
        }

        @Override
        public String toString() { return name; }
    }

    static final List<Case> CASES = Arrays.asList(
            new Case("无权限", 403, () -> get("/api/p/access")),
            new Case("资源不存在", 404, () -> get("/api/p/not-found")),
            new Case("业务错误", 400, () -> get("/api/p/business")),
            new Case("参数错误", 400, () -> get("/api/p/illegal-argument")),
            new Case("唯一键冲突", 400, () -> get("/api/p/duplicate")),
            new Case("数据完整性", 400, () -> get("/api/p/integrity")),
            new Case("缺参数", 400, () -> get("/api/p/param")),
            new Case("类型不匹配", 400, () -> get("/api/p/type/abc")),
            new Case("请求体不可读", 400, () -> post("/api/p/body").contentType(MediaType.APPLICATION_JSON).content("{bad")),
            new Case("请求方法不支持", 405, () -> put("/api/p/map")),
            new Case("Content-Type 不支持", 415, () -> post("/api/p/body").contentType(MediaType.TEXT_PLAIN).content("{}")),
            new Case("上传过大", 413, () -> post("/api/p/too-large")),
            new Case("上传格式不对", 400, () -> post("/api/p/multipart")),
            new Case("数据库错误", 500, () -> get("/api/p/data-access")),
            new Case("返回结果序列化失败", 500, () -> get("/api/p/not-writable")),
            new Case("运行时错误", 500, () -> get("/api/p/runtime")),
            new Case("受检异常", 500, () -> get("/api/p/checked")));

    static final List<String> NON_JSON_ACCEPTS = Arrays.asList("application/xml", "text/plain", "text/html");

    static Stream<Arguments> nonJsonAccepts() {
        List<Arguments> args = new ArrayList<>();
        for (Case c : CASES) {
            for (String accept : NON_JSON_ACCEPTS) {
                args.add(Arguments.of(c, accept));
            }
        }
        // 返回格式本身无法满足（接口只能写 JSON）：只有非 JSON 的 Accept 才会出现
        Case notAcceptable = new Case("返回格式不支持", 406, () -> get("/api/p/map"));
        for (String accept : NON_JSON_ACCEPTS) {
            args.add(Arguments.of(notAcceptable, accept));
        }
        return args.stream();
    }

    static Stream<Arguments> jsonAccept() {
        return CASES.stream().map(c -> Arguments.of(c, MediaType.APPLICATION_JSON_VALUE));
    }

    private MockMvc mvc;
    private Logger resolverLogger;
    private ListAppender<ILoggingEvent> resolverLogs;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new ProbeController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        resolverLogger = (Logger) LoggerFactory.getLogger(ExceptionHandlerExceptionResolver.class);
        resolverLogs = new ListAppender<>();
        resolverLogs.start();
        resolverLogger.addAppender(resolverLogs);
    }

    @AfterEach
    void tearDown() {
        resolverLogger.detachAppender(resolverLogs);
    }

    private void assertJsonError(Case c, String accept) throws Exception {
        MvcResult result = mvc.perform(c.request.get().header("Accept", accept)).andReturn();
        String body = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        String where = c.name + " / Accept: " + accept + " -> " + result.getResponse().getStatus()
                + " " + result.getResponse().getContentType() + " " + body;
        assertEquals(c.status, result.getResponse().getStatus(), where);
        assertNotNull(result.getResponse().getContentType(), "缺 Content-Type: " + where);
        assertTrue(MediaType.parseMediaType(result.getResponse().getContentType()).isCompatibleWith(MediaType.APPLICATION_JSON),
                "应返回 JSON: " + where);
        assertTrue(body.contains("\"error\"") && body.contains("\"message\""), "正文应有 error 和 message: " + where);
        assertFalse(resolverLogs.list.stream().anyMatch(e -> e.getLevel() == Level.WARN
                        && e.getFormattedMessage().startsWith("Failure in @ExceptionHandler")),
                "处理方法不应失败: " + where + " " + resolverLogs.list);
    }

    @ParameterizedTest(name = "{0} / Accept: {1}")
    @MethodSource("nonJsonAccepts")
    void errorIsJsonWhateverTheAccept(Case c, String accept) throws Exception {
        assertJsonError(c, accept);
    }

    @ParameterizedTest(name = "{0} / Accept: {1}")
    @MethodSource("jsonAccept")
    void jsonAcceptUnchanged(Case c, String accept) throws Exception {
        assertJsonError(c, accept);
    }

    /** 405 的 Allow、415 的 Accept 响应头在非 JSON 的 Accept 下也保留 */
    @Test
    void allowAndAcceptHeadersKept() throws Exception {
        mvc.perform(put("/api/p/map").header("Accept", "text/html"))
                .andExpect(header().string("Allow", containsString("GET")));
        mvc.perform(post("/api/p/body").contentType(MediaType.TEXT_PLAIN).content("{}").header("Accept", "application/xml"))
                .andExpect(header().string("Accept", containsString("application/json")));
    }

    /** 找不到地址：不在这里写 JSON，而是 sendError(404) 交给 /error 输出（Accept 不同输出不同，见 ApiAwareErrorController） */
    @ParameterizedTest(name = "Accept: {0}")
    @org.junit.jupiter.params.provider.ValueSource(strings = {"application/json", "application/xml", "text/plain", "text/html"})
    void noResourceIsHandedToErrorPage(String accept) throws Exception {
        MvcResult result = mvc.perform(get("/api/p/no-resource").header("Accept", accept)).andReturn();
        assertEquals(404, result.getResponse().getStatus(), "Accept: " + accept);
        assertEquals("", result.getResponse().getContentAsString(), "应由 /error 输出正文: " + accept);
        assertFalse(resolverLogs.list.stream().anyMatch(e -> e.getLevel() == Level.WARN
                        && e.getFormattedMessage().startsWith("Failure in @ExceptionHandler")),
                "处理方法不应失败: " + accept + " " + resolverLogs.list);
    }

    /** 新加处理方法时防遗漏：上面的用例要覆盖 GlobalExceptionHandler 的每一个处理方法 */
    @Test
    void everyHandlerMethodIsCovered() {
        List<String> handlers = new ArrayList<>();
        for (Method m : GlobalExceptionHandler.class.getDeclaredMethods()) {
            if (m.isAnnotationPresent(org.springframework.web.bind.annotation.ExceptionHandler.class)) {
                handlers.add(m.getName());
            }
        }
        // 17 个按 CASES 触发 + 406、404（找不到地址）各单独触发
        assertEquals(CASES.size() + 2, handlers.size(),
                "GlobalExceptionHandler 的处理方法数变了，请在 CASES 里补上新方法的触发请求: " + handlers);
    }
}
