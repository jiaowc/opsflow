package com.opsflow.common.util;

/**
 * 错误信息摘要：取首个非空行（去掉首尾空白），最长 {@link #MAX_LENGTH} 字符；没有内容返回 null。
 * 构建历史阶段的 errorMessage、工作台「最近失败」的 reason 共用，完整内容仍在阶段日志里。
 */
public final class StageErrorSummary {

    public static final int MAX_LENGTH = 200;

    private StageErrorSummary() {
    }

    public static String summarize(String message) {
        if (message == null) {
            return null;
        }
        for (String line : message.split("\\r?\\n|\\r")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                return trimmed.length() > MAX_LENGTH ? trimmed.substring(0, MAX_LENGTH) : trimmed;
            }
        }
        return null;
    }
}
