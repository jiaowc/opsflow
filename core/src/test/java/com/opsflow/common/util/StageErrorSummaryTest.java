package com.opsflow.common.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 错误信息摘要（构建历史阶段、工作台最近失败共用）：首个非空行、去首尾空白、最长 200 字符 */
class StageErrorSummaryTest {

    @Test
    void takesFirstNonBlankLineTrimmedAndCapped() {
        assertEquals("编译失败", StageErrorSummary.summarize("\r\n  \n  编译失败  \r\n第二行"));
        String longLine = new String(new char[260]).replace('\0', 'x');
        assertEquals(StageErrorSummary.MAX_LENGTH, StageErrorSummary.summarize(longLine).length());
        assertEquals(200, StageErrorSummary.MAX_LENGTH);
    }

    @Test
    void blankOrNullGivesNull() {
        assertNull(StageErrorSummary.summarize(null));
        assertNull(StageErrorSummary.summarize(" \n \r\n "));
    }
}
