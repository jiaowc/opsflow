package com.opsflow.config;

/**
 * 迁移脚本静态检查共用的正则片段。
 */
final class MigrationSqlPatterns {

    /**
     * SQL 单引号字符串的内容（不含两边的引号），允许 {@code \'}、{@code \\} 这类反斜杠转义。
     * <p>
     * 用「展开循环」写法：普通字符段用占有量词一次吃完，只在遇到转义时进一层循环，
     * 递归深度只和转义个数有关；不要写成 {@code (?:[^'\\]|\\.)*}，那样每个字符递归一层，长字符串会 StackOverflow。
     * </p>
     */
    static final String QUOTED_BODY = "[^'\\\\]*+(?:\\\\.[^'\\\\]*+)*+";

    private MigrationSqlPatterns() {
    }
}
