package com.opsflow.web.exception;

import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.web.servlet.error.DefaultErrorAttributes;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.WebRequest;

import java.util.Map;

/**
 * 经 Spring Boot /error 输出的错误（没有对应接口或静态文件的 404，以及过滤器、容器层面的错误）
 * 不经过 {@link GlobalExceptionHandler}。这里在 Boot 默认字段（timestamp/status/path）的基础上，
 * 把 error 换成中文类别并补上 message，与接口其他错误的 {"error","message"} 一致；
 * 文案按状态码固定，不回显异常原文。
 * 注册为 Bean 后 Boot 的 ErrorMvcAutoConfiguration 不再创建默认的 ErrorAttributes。
 */
@Component
public class ApiErrorAttributes extends DefaultErrorAttributes {

    @Override
    public Map<String, Object> getErrorAttributes(WebRequest webRequest, ErrorAttributeOptions options) {
        Map<String, Object> attributes = super.getErrorAttributes(webRequest, options);
        Object status = attributes.get("status");
        if (!(status instanceof Integer)) {
            return attributes;
        }
        HttpStatus httpStatus = HttpStatus.resolve((Integer) status);
        if (httpStatus == null) {
            // 例如直接访问 /error（状态 999），保持默认输出
            return attributes;
        }
        Object path = attributes.get("path");
        String[] text = describe(httpStatus, path != null ? path.toString() : "");
        attributes.put("error", text[0]);
        attributes.put("message", text[1]);
        return attributes;
    }

    /** 状态码对应的中文类别和说明；错误页的标题也用它（{@link ApiAwareErrorController}） */
    static String[] describe(HttpStatus status, String path) {
        if (status.is5xxServerError()) {
            return new String[]{"服务器错误", "服务器内部错误，请稍后重试或联系管理员"};
        }
        switch (status) {
            case NOT_FOUND:
                return new String[]{"资源不存在", "接口或资源不存在: " + path};
            case BAD_REQUEST:
                return new String[]{"参数错误", "请求格式不正确"};
            case UNAUTHORIZED:
                return new String[]{"未登录", "未登录，请先登录"};
            case FORBIDDEN:
                return new String[]{"无权限", "没有访问权限"};
            case METHOD_NOT_ALLOWED:
                return new String[]{"请求方法不支持", "接口不支持该请求方法"};
            case NOT_ACCEPTABLE:
                return new String[]{"返回格式不支持", "接口只能返回 JSON，请把 Accept 设为 application/json 或 */*"};
            case PAYLOAD_TOO_LARGE:
                return new String[]{"上传文件过大", "上传内容超过大小限制"};
            case UNSUPPORTED_MEDIA_TYPE:
                return new String[]{"请求格式不支持", "接口不支持该 Content-Type"};
            default:
                return new String[]{"请求错误", "请求无法处理（HTTP " + status.value() + "）"};
        }
    }
}
