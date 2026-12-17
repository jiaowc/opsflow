package com.opsflow.integration.pipeline.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 多个 JUnit XML 报告的汇总，以及转成阶段结果（report.* 键）。
 * <p>失败用例最多保留 {@link #MAX_FAILED_CASES} 条、每条消息最多 {@link #MAX_MESSAGE_CHARS} 个字符，
 * 保证阶段输出（text 列）放得下；超出时 truncated=true，其余失败见阶段日志。</p>
 */
@Data
public class JUnitSummary {

    public static final int MAX_FAILED_CASES = 20;
    public static final int MAX_MESSAGE_CHARS = 1024;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private int total;
    private int passed;
    /** failures + errors */
    private int failed;
    private int skipped;
    /** 成功解析的报告文件数 */
    private int files;
    /** 解析失败（格式不对、带 DOCTYPE）的文件数 */
    private int badFiles;
    private boolean truncated;
    private List<FailedCase> failedCases = new ArrayList<>();

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class FailedCase {
        private String suite;
        private String name;
        private String message;
    }

    /** 记一个失败用例：超过上限只计数、标记截断 */
    void addFailedCase(String suite, String name, String message) {
        if (failedCases.size() >= MAX_FAILED_CASES) {
            truncated = true;
            return;
        }
        failedCases.add(new FailedCase(suite, name, cut(message)));
    }

    static String cut(String message) {
        if (message == null || message.length() <= MAX_MESSAGE_CHARS) {
            return message;
        }
        int end = MAX_MESSAGE_CHARS;
        if (Character.isHighSurrogate(message.charAt(end - 1))) {
            end--;
        }
        return message.substring(0, end);
    }

    /**
     * 转成阶段结果。没有解析到任何报告时不写通过/失败/跳过数（前端显示为空）。
     *
     * @param mode           测试不通过时的处理（fail / warn）
     * @param reportsMissing 填了报告路径但一个文件都没找到
     */
    public Map<String, String> toReportData(String mode, boolean reportsMissing) {
        Map<String, String> data = new LinkedHashMap<>();
        data.put("report.kind", "test");
        data.put("report.mode", mode);
        data.put("report.files", String.valueOf(files));
        data.put("report.reportsMissing", String.valueOf(reportsMissing));
        data.put("report.truncated", String.valueOf(truncated));
        if (files > 0) {
            data.put("report.total", String.valueOf(total));
            data.put("report.passed", String.valueOf(passed));
            data.put("report.failed", String.valueOf(failed));
            data.put("report.skipped", String.valueOf(skipped));
            List<Map<String, String>> cases = new ArrayList<>();
            for (FailedCase c : failedCases) {
                Map<String, String> item = new LinkedHashMap<>();
                item.put("suite", c.getSuite());
                item.put("name", c.getName());
                item.put("message", c.getMessage());
                cases.add(item);
            }
            try {
                data.put("report.failedCases", MAPPER.writeValueAsString(cases));
            } catch (Exception e) {
                data.put("report.failedCases", "[]");
            }
        }
        return data;
    }
}
