package com.opsflow.common.exception;

/**
 * 资源不存在（HTTP 404），例如按 ID 查详情时记录不存在。
 * <p>
 * 继承 {@link BusinessException}，原来按 BusinessException 捕获的地方行为不变；
 * 全局异常处理器单独把它转成 404。
 */
public class NotFoundException extends BusinessException {

    public NotFoundException(String message) {
        super(message);
    }
}
