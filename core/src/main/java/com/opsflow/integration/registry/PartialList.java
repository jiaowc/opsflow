package com.opsflow.integration.registry;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 没有取全的列表：镜像仓库翻页到上限、超时或中途某页请求失败时，返回已经取到的部分并带上原因。
 * <p>本身就是 {@link List}，接口签名和 JSON 形状都不变；需要提示用户的地方（如 {@code RegistryController}）用
 * {@link #reasonOf(List)} 判断。</p>
 */
public final class PartialList<T> extends ArrayList<T> {

    private static final long serialVersionUID = 1L;

    /** 翻页数到了 opsflow.registry.list-max-pages */
    public static final String REASON_PAGES = "pages";
    /** 总耗时超过 opsflow.registry.list-timeout-ms */
    public static final String REASON_TIMEOUT = "timeout";
    /** 后面某一页请求失败 */
    public static final String REASON_ERROR = "error";

    private final String reason;

    private PartialList(Collection<? extends T> items, String reason) {
        super(items);
        this.reason = reason;
    }

    public static <T> PartialList<T> truncated(Collection<? extends T> items, String reason) {
        return new PartialList<>(items, reason);
    }

    public boolean isTruncated() {
        return true;
    }

    public String getReason() {
        return reason;
    }

    /** 列表没取全时返回原因，否则返回 null */
    public static String reasonOf(List<?> list) {
        return list instanceof PartialList ? ((PartialList<?>) list).getReason() : null;
    }

    /** 由 source 派生出的新列表（排序、截取后）沿用 source 的「没取全」标记 */
    public static <T> List<T> sameCompleteness(List<?> source, List<T> derived) {
        String reason = reasonOf(source);
        return reason == null ? derived : truncated(derived, reason);
    }
}
