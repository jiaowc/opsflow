package com.opsflow.web.support;

import com.opsflow.integration.registry.PartialList;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;

/**
 * 列表没取全（{@link PartialList}）时给当前响应带上 {@value #NAME}，值是原因：pages / timeout / error；响应体仍是数组。
 */
public final class PartialListHeader {

    public static final String NAME = "X-OpsFlow-List-Truncated";

    private PartialListHeader() {
    }

    /** 没取全就写响应头；原样返回列表 */
    public static <T> List<T> mark(List<T> list) {
        String reason = PartialList.reasonOf(list);
        if (reason == null) {
            return list;
        }
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        HttpServletResponse response = attrs instanceof ServletRequestAttributes
                ? ((ServletRequestAttributes) attrs).getResponse() : null;
        if (response != null) {
            response.setHeader(NAME, reason);
        }
        return list;
    }
}
