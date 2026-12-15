package com.opsflow.common.util;

/**
 * 启用 / 停用状态（1 启用，0 停用）的取值约定。
 */
public final class StatusFlag {

    public static final int ENABLED = 1;
    public static final int DISABLED = 0;

    private StatusFlag() {
    }

    /** 新建时用：请求里明确传 0 才停用，不传或传其他值都按启用 */
    public static int enabledUnlessDisabled(Integer requested) {
        return requested != null && requested == DISABLED ? DISABLED : ENABLED;
    }
}
