package com.opsflow.web.exception;

import org.slf4j.Logger;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 调用方错误（4xx）日志：统一记一行 WARN「类别: 详情（方法 路径[，位置 类.方法(文件:行)]）」。
 * <p>
 * 全局异常处理和自己直接返回 4xx 的接口（如 Git Webhook）共用，日志记在调用方传入的 logger 下。
 * 路径用 getRequestURI，不带查询串，避免把 token 之类的参数写进日志；
 * 传了异常（项目代码自己抛的）时带抛出位置，完整堆栈只在 DEBUG 输出。
 * </p>
 */
public final class ClientErrorLog {

    private ClientErrorLog() {
    }

    /**
     * 记一行调用方错误。
     *
     * @param logger   记到哪个 logger 下
     * @param request  当前请求，取方法和路径
     * @param category 类别，如「业务错误」「资源不存在」
     * @param detail   详情，调用方保证不含密钥、令牌等敏感值
     * @param e        项目代码抛出的异常；没有时传 null，不记位置和堆栈
     */
    public static void warn(Logger logger, HttpServletRequest request, String category, String detail, Throwable e) {
        String where = request.getMethod() + " " + request.getRequestURI();
        StackTraceElement site = e != null ? throwSite(e) : null;
        if (site != null) {
            logger.warn("{}: {}（{}，位置 {}）", category, detail, where, site);
        } else {
            logger.warn("{}: {}（{}）", category, detail, where);
        }
        if (e != null) {
            logger.debug(category + "堆栈", e);
        }
    }

    /** 抛出位置：堆栈里第一个项目自己的帧（com.opsflow.），没有时取第一帧 */
    static StackTraceElement throwSite(Throwable e) {
        StackTraceElement[] trace = e.getStackTrace();
        if (trace == null || trace.length == 0) {
            return null;
        }
        for (StackTraceElement frame : trace) {
            if (frame.getClassName().startsWith("com.opsflow.")) {
                return frame;
            }
        }
        return trace[0];
    }
}
