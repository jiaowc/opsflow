package com.opsflow.web.exception;

import com.opsflow.common.exception.AccessDeniedException;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.exception.NotFoundException;
import com.opsflow.web.audit.AuditLogInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.servlet.autoconfigure.MultipartProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.unit.DataSize;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 全局异常处理器
 */
@ControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger logger = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** 上传大小上限（spring.servlet.multipart），只用于提示文案；没有时用通用文案 */
    @Autowired(required = false)
    private MultipartProperties multipartProperties;

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleAccessDeniedException(AccessDeniedException e, HttpServletRequest request) {
        request.setAttribute(AuditLogInterceptor.ATTR_ERROR_MESSAGE, e.getMessage());
        warnClientError(request, "无权限", e.getMessage(), e);
        return ErrorResponses.of(HttpStatus.FORBIDDEN, "无权限", e.getMessage());
    }

    /** 资源不存在：404；比 BusinessException 更具体，Spring 会优先选这个方法 */
    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNotFoundException(NotFoundException e, HttpServletRequest request) {
        request.setAttribute(AuditLogInterceptor.ATTR_ERROR_MESSAGE, e.getMessage());
        warnClientError(request, "资源不存在", e.getMessage(), e);
        return ErrorResponses.of(HttpStatus.NOT_FOUND, "资源不存在", e.getMessage());
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Map<String, Object>> handleBusinessException(BusinessException e, HttpServletRequest request) {
        request.setAttribute(AuditLogInterceptor.ATTR_ERROR_MESSAGE, e.getMessage());
        warnClientError(request, "业务错误", e.getMessage(), e);
        return ErrorResponses.of(HttpStatus.BAD_REQUEST, "业务错误", e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalArgumentException(IllegalArgumentException e, HttpServletRequest request) {
        request.setAttribute(AuditLogInterceptor.ATTR_ERROR_MESSAGE, e.getMessage());
        // 绝大多数来自接口参数校验，属于调用方错误：一行 WARN 带抛出位置，完整堆栈只在 DEBUG 输出
        warnClientError(request, "参数错误", e.getMessage(), e);
        return ErrorResponses.of(HttpStatus.BAD_REQUEST, "参数错误", e.getMessage());
    }

    /** 唯一键冲突：只告诉用户「已存在」，不回显 SQL */
    @ExceptionHandler(org.springframework.dao.DuplicateKeyException.class)
    public ResponseEntity<Map<String, Object>> handleDuplicateKey(org.springframework.dao.DuplicateKeyException e, HttpServletRequest request) {
        warnClientError(request, "唯一键冲突", rootMessage(e), null);
        return badRequest(request, "参数错误", "名称或唯一标识已存在，请更换后重试");
    }

    /** 必填列为空、内容超长、外键约束等 */
    @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, Object>> handleDataIntegrity(org.springframework.dao.DataIntegrityViolationException e, HttpServletRequest request) {
        String root = rootMessage(e);
        warnClientError(request, "数据完整性错误", root, null);
        String message = "提交的数据不符合要求，请检查必填项和内容长度";
        if (root.contains("Data too long")) {
            message = "内容超出长度限制，请缩短后重试";
        } else if (root.contains("doesn't have a default value") || root.contains("cannot be null")) {
            message = "缺少必填项，请补全后重试";
        } else if (root.contains("Duplicate entry")) {
            message = "名称或唯一标识已存在，请更换后重试";
        }
        return badRequest(request, "参数错误", message);
    }

    @ExceptionHandler(org.springframework.web.bind.MissingServletRequestParameterException.class)
    public ResponseEntity<Map<String, Object>> handleMissingParameter(
            org.springframework.web.bind.MissingServletRequestParameterException e, HttpServletRequest request) {
        String message = "缺少必填参数: " + e.getParameterName();
        warnClientError(request, "参数错误", message, null);
        return badRequest(request, "参数错误", message);
    }

    @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> handleTypeMismatch(
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        // 只记参数名，不记传入的值（可能是任意用户输入）
        String message = "参数 " + e.getName() + " 格式不正确";
        warnClientError(request, "参数错误", message, null);
        return badRequest(request, "参数错误", message);
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleNotReadable(
            org.springframework.http.converter.HttpMessageNotReadableException e, HttpServletRequest request) {
        warnClientError(request, "请求体无法解析", rootMessage(e), null);
        return badRequest(request, "参数错误", "请求体格式不正确");
    }

    /** 接口不支持该请求方法：405，Allow 头列出支持的方法；属于调用方错误，只记一行 WARN */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException e, HttpServletRequest request) {
        String message = "接口不支持 " + e.getMethod() + " 请求";
        request.setAttribute(AuditLogInterceptor.ATTR_ERROR_MESSAGE, message);
        warnClientError(request, "请求方法不支持", message, null);
        ResponseEntity.BodyBuilder builder = ErrorResponses.status(HttpStatus.METHOD_NOT_ALLOWED);
        Set<HttpMethod> allowed = e.getSupportedHttpMethods();
        if (allowed != null && !allowed.isEmpty()) {
            builder.allow(allowed.toArray(new HttpMethod[0]));
        }
        return builder.body(ErrorResponses.body("请求方法不支持", message));
    }

    /** 请求的 Content-Type 接口不支持：415，Accept 头列出支持的格式 */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> handleMediaTypeNotSupported(
            HttpMediaTypeNotSupportedException e, HttpServletRequest request) {
        MediaType contentType = e.getContentType();
        String actual = contentType != null ? contentType.getType() + "/" + contentType.getSubtype() : "未指定";
        List<MediaType> supported = e.getSupportedMediaTypes();
        String message = "接口不支持 Content-Type: " + actual;
        if (supported != null && !supported.isEmpty()) {
            message += "，请使用 " + MediaType.toString(supported);
        }
        request.setAttribute(AuditLogInterceptor.ATTR_ERROR_MESSAGE, message);
        warnClientError(request, "请求格式不支持", "Content-Type " + actual, null);
        ResponseEntity.BodyBuilder builder = ErrorResponses.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        if (supported != null && !supported.isEmpty()) {
            builder.header(HttpHeaders.ACCEPT, MediaType.toString(supported));
        }
        return builder.body(ErrorResponses.body("请求格式不支持", message));
    }

    /**
     * 客户端要求的返回格式无法满足：406。
     * 返回体经 {@link ErrorResponses} 预设 application/json，不再按 Accept 协商，所以能写出 JSON 说明。
     */
    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public ResponseEntity<Map<String, Object>> handleMediaTypeNotAcceptable(
            HttpMediaTypeNotAcceptableException e, HttpServletRequest request) {
        String message = "接口只能返回 JSON，请把 Accept 设为 application/json 或 */*";
        request.setAttribute(AuditLogInterceptor.ATTR_ERROR_MESSAGE, message);
        warnClientError(request, "返回格式不支持", "Accept=" + request.getHeader(HttpHeaders.ACCEPT), null);
        return ErrorResponses.of(HttpStatus.NOT_ACCEPTABLE, "返回格式不支持", message);
    }

    /** 上传内容超过 spring.servlet.multipart 的大小限制：413，提示里写明上限 */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handleMaxUploadSize(
            MaxUploadSizeExceededException e, HttpServletRequest request) {
        String message = uploadLimitMessage();
        request.setAttribute(AuditLogInterceptor.ATTR_ERROR_MESSAGE, message);
        warnClientError(request, "上传文件过大", rootMessage(e), null);
        return ErrorResponses.of(HttpStatus.PAYLOAD_TOO_LARGE, "上传文件过大", message);
    }

    /** 其他 multipart 解析失败（格式不对、流中断等） */
    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<Map<String, Object>> handleMultipart(MultipartException e, HttpServletRequest request) {
        warnClientError(request, "上传内容无法解析", rootMessage(e), null);
        return badRequest(request, "参数错误", "上传内容格式不正确");
    }

    private String uploadLimitMessage() {
        List<String> limits = new ArrayList<>();
        if (multipartProperties != null) {
            if (isLimited(multipartProperties.getMaxFileSize())) {
                limits.add("单个文件不超过 " + formatSize(multipartProperties.getMaxFileSize()));
            }
            if (isLimited(multipartProperties.getMaxRequestSize())) {
                limits.add("整个请求不超过 " + formatSize(multipartProperties.getMaxRequestSize()));
            }
        }
        if (limits.isEmpty()) {
            return "上传内容超过大小限制";
        }
        return "上传内容超过大小限制：" + String.join("，", limits);
    }

    private static boolean isLimited(DataSize size) {
        return size != null && size.toBytes() > 0;
    }

    static String formatSize(DataSize size) {
        long bytes = size.toBytes();
        if (bytes % (1024L * 1024) == 0) {
            return (bytes / (1024L * 1024)) + "MB";
        }
        if (bytes % 1024 == 0) {
            return (bytes / 1024) + "KB";
        }
        return bytes + "B";
    }

    /** 其余数据库错误：详情只进日志，避免把 SQL 和表结构返回给前端 */
    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    public ResponseEntity<Map<String, Object>> handleDataAccess(org.springframework.dao.DataAccessException e, HttpServletRequest request) {
        String message = "数据库操作失败，请稍后重试或联系管理员";
        request.setAttribute(AuditLogInterceptor.ATTR_ERROR_MESSAGE, message);
        logger.error("数据库错误: {}", e.getMessage(), e);
        return ErrorResponses.of(HttpStatus.INTERNAL_SERVER_ERROR, "服务器错误", message);
    }

    /** 调用方错误（4xx）统一记一行 WARN，格式见 {@link ClientErrorLog#warn} */
    private static void warnClientError(HttpServletRequest request, String category, String detail, Throwable e) {
        ClientErrorLog.warn(logger, request, category, detail, e);
    }

    /**
     * 接口返回值写成 JSON 失败（服务端问题）：500 + 通用说明，不回显 Jackson 原文（含类名、字段路径），
     * 详情和堆栈只进 ERROR 日志。Jackson 失败前可能已写出半截内容，响应还没提交时先清掉。
     */
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotWritableException.class)
    public ResponseEntity<Map<String, Object>> handleNotWritable(
            org.springframework.http.converter.HttpMessageNotWritableException e,
            HttpServletRequest request, HttpServletResponse response) {
        String message = "服务器处理响应时出错";
        request.setAttribute(AuditLogInterceptor.ATTR_ERROR_MESSAGE, message);
        logger.error("返回结果序列化失败（{} {}）: {}", request.getMethod(), request.getRequestURI(), e.getMessage(), e);
        if (!response.isCommitted()) {
            response.resetBuffer();
        }
        return ErrorResponses.of(HttpStatus.INTERNAL_SERVER_ERROR, "服务器错误", message);
    }

    private ResponseEntity<Map<String, Object>> badRequest(HttpServletRequest request, String title, String message) {
        request.setAttribute(AuditLogInterceptor.ATTR_ERROR_MESSAGE, message);
        return ErrorResponses.of(HttpStatus.BAD_REQUEST, title, message);
    }

    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage() != null ? root.getMessage() : root.getClass().getSimpleName();
    }

    /**
     * 没有对应接口、也没有对应静态文件（如 /api/不存在、/favicon.ico）：照旧按 404 交给 /error 输出
     * （{@link ApiAwareErrorController}：接口路径是 JSON，页面是中文错误页），不记 ERROR。
     * Spring 6.1 起这种情况抛 NoResourceFoundException，不单独处理会落到下面的兜底变成 500。
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public void handleNoResource(HttpServletResponse response) throws IOException {
        response.sendError(HttpServletResponse.SC_NOT_FOUND);
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<Map<String, Object>> handleRuntimeException(RuntimeException e, HttpServletRequest request) {
        request.setAttribute(AuditLogInterceptor.ATTR_ERROR_MESSAGE, e.getMessage());
        logger.error("运行时错误: {}", e.getMessage(), e);
        return ErrorResponses.of(HttpStatus.INTERNAL_SERVER_ERROR, "服务器错误", e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleException(Exception e, HttpServletRequest request) {
        request.setAttribute(AuditLogInterceptor.ATTR_ERROR_MESSAGE, e.getMessage());
        logger.error("未知错误: {}", e.getMessage(), e);
        return ErrorResponses.of(HttpStatus.INTERNAL_SERVER_ERROR, "未知错误", e.getMessage());
    }
}


