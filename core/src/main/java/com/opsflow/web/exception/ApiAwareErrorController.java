package com.opsflow.web.exception;

import com.opsflow.web.assets.StaticAssetVersions;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.web.ErrorProperties;
import org.springframework.boot.autoconfigure.web.WebProperties;
import org.springframework.boot.webmvc.autoconfigure.error.BasicErrorController;
import org.springframework.boot.webmvc.autoconfigure.error.ErrorViewResolver;
import org.springframework.boot.webmvc.error.ErrorAttributes;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.util.StreamUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.View;
import org.springframework.web.servlet.view.json.JacksonJsonView;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.web.util.HtmlUtils;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 替换 Spring Boot 默认的 /error 控制器（Boot 的 BasicErrorController 是
 * {@code @ConditionalOnMissingBean(ErrorController.class)}，注册本类后不再创建）：
 * <ul>
 *   <li>接口路径（{@code /api/**}）不论请求头 Accept 是什么都返回 JSON（{@link ApiErrorAttributes} 的字段），
 *       浏览器直接打开接口地址出错时也是 JSON；</li>
 *   <li>其他路径的浏览器请求返回中文错误页（模板 {@value #TEMPLATE}，按 404 / 其他 4xx / 5xx 区分，
 *       带「返回工作台」），不再是英文的 Whitelabel 页。页面不回显请求路径和异常原文，不显示品牌。
 *       模板引用的样式和脚本经 {@link StaticAssetVersions#rewriteHtml} 加上 {@code ?v=}，和主页面共用同一份长期缓存。</li>
 * </ul>
 * {@code server.error.*} 配置仍经父类生效。
 */
@Controller
@RequestMapping("${server.error.path:${error.path:/error}}")
public class ApiAwareErrorController extends BasicErrorController {

    /** 错误页模板：不放在 static 下，不能被直接访问，也不会被 Boot 的 error/4xx.html 约定自动选中 */
    static final String TEMPLATE = "error-page/error.html";

    private static final String API_PREFIX = "/api/";

    /** 和接口 JSON 同一个映射器（Spring Boot 的 Jackson 3） */
    private final JsonMapper objectMapper;
    private final StaticAssetVersions assetVersions;
    private volatile String template;

    @Autowired
    public ApiAwareErrorController(ErrorAttributes errorAttributes, WebProperties webProperties,
                                   ObjectProvider<ErrorViewResolver> errorViewResolvers, JsonMapper objectMapper,
                                   StaticAssetVersions assetVersions) {
        this(errorAttributes, webProperties.getError(),
                errorViewResolvers.orderedStream().collect(Collectors.toList()), objectMapper, assetVersions);
    }

    ApiAwareErrorController(ErrorAttributes errorAttributes, ErrorProperties errorProperties,
                            List<ErrorViewResolver> errorViewResolvers, JsonMapper objectMapper,
                            StaticAssetVersions assetVersions) {
        super(errorAttributes, errorProperties, errorViewResolvers);
        this.objectMapper = objectMapper;
        this.assetVersions = assetVersions;
    }

    /** JSON 分支：预设 application/json，Accept 为 xml、纯文本等时也能写出正文（不再是空正文） */
    @Override
    @RequestMapping
    public ResponseEntity<Map<String, Object>> error(HttpServletRequest request) {
        ResponseEntity<Map<String, Object>> entity = super.error(request);
        if (entity.getBody() == null) {
            return entity;
        }
        return ErrorResponses.status(HttpStatus.valueOf(entity.getStatusCode().value())).body(entity.getBody());
    }

    /** 浏览器分支（Accept 含 text/html） */
    @Override
    @RequestMapping(produces = MediaType.TEXT_HTML_VALUE)
    public ModelAndView errorHtml(HttpServletRequest request, HttpServletResponse response) {
        boolean direct = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) == null;
        HttpStatus status = direct ? HttpStatus.NOT_FOUND : getStatus(request);
        response.setStatus(status.value());
        if (isApiPath(request)) {
            Map<String, Object> model = getErrorAttributes(request, getErrorAttributeOptions(request, MediaType.ALL));
            JacksonJsonView json = new JacksonJsonView(objectMapper);
            return new ModelAndView(json, model);
        }
        // 每次渲染时改写：StaticAssetVersions 自己缓存版本号，开发时改了文件也能拿到新版本号
        return new ModelAndView(new ErrorPageView(status, assetVersions.rewriteHtml(template())));
    }

    private static boolean isApiPath(HttpServletRequest request) {
        Object uri = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        String path = uri != null ? uri.toString() : request.getRequestURI();
        String context = request.getContextPath();
        if (context != null && !context.isEmpty() && path.startsWith(context)) {
            path = path.substring(context.length());
        }
        return path.startsWith(API_PREFIX);
    }

    private String template() {
        String cached = template;
        if (cached == null) {
            try (InputStream in = new ClassPathResource(TEMPLATE).getInputStream()) {
                cached = StreamUtils.copyToString(in, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException("读取错误页模板失败: " + TEMPLATE, e);
            }
            template = cached;
        }
        return cached;
    }

    /** 404 / 4xx / 5xx：决定页面说明和前端切换语言时用的文案 */
    static String kind(HttpStatus status) {
        if (status == HttpStatus.NOT_FOUND) {
            return "404";
        }
        return status.is5xxServerError() ? "5xx" : "4xx";
    }

    static String title(HttpStatus status) {
        if (status == HttpStatus.NOT_FOUND) {
            return "页面不存在";
        }
        return ApiErrorAttributes.describe(status, "")[0];
    }

    static String description(String kind) {
        switch (kind) {
            case "404":
                return "你访问的页面不存在，可能地址有误或页面已移除。";
            case "5xx":
                return "服务器出了点问题，请稍后重试；如果一直出现，请联系管理员。";
            default:
                return "请求无法完成，请检查后重试。";
        }
    }

    /** 只替换状态码、标题、说明等固定文字（都经 HTML 转义），不放任何来自请求或异常的内容 */
    static final class ErrorPageView implements View {
        private final HttpStatus status;
        private final String template;

        ErrorPageView(HttpStatus status, String template) {
            this.status = status;
            this.template = template;
        }

        @Override
        public String getContentType() {
            return MediaType.TEXT_HTML_VALUE + ";charset=UTF-8";
        }

        @Override
        public void render(Map<String, ?> model, HttpServletRequest request, HttpServletResponse response) throws IOException {
            String kind = kind(status);
            String html = template
                    .replace("{{status}}", String.valueOf(status.value()))
                    .replace("{{kind}}", kind)
                    .replace("{{title}}", HtmlUtils.htmlEscape(title(status)))
                    .replace("{{description}}", HtmlUtils.htmlEscape(description(kind)));
            response.setContentType(getContentType());
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.getWriter().write(html);
        }
    }
}
