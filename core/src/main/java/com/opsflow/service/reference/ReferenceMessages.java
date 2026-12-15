package com.opsflow.service.reference;

import java.util.List;

/**
 * 删除被拒时的提示文案：列出引用方名字，过长时截断。
 */
public final class ReferenceMessages {

    /** 提示里最多列出的名字个数 */
    public static final int MAX_NAMES = 5;

    /** 资源有启用/停用开关时追加的建议 */
    public static final String DISABLE_HINT = "不再使用可改为禁用";

    private ReferenceMessages() {
    }

    /**
     * 拼接引用方名字：「a、b、c」，超过 {@link #MAX_NAMES} 个时写成「a、b、c、d、e 等 N 个」。
     *
     * @param names 引用方名字，不能为空列表
     * @return 拼好的名字串
     */
    public static String joinNames(List<String> names) {
        if (names.size() <= MAX_NAMES) {
            return String.join("、", names);
        }
        return String.join("、", names.subList(0, MAX_NAMES)) + " 等 " + names.size() + " 个";
    }
}
