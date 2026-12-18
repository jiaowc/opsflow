package com.opsflow.service.impl.pipeline;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.dao.model.BuildJobStage;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 阶段结果（report）：从 {@code build_job_stage.output_data} 里取 {@code report.} 开头的键，去掉前缀，
 * 数字、布尔、失败用例和未通过的门禁条件转成对应类型，交给阶段视图和阶段日志接口。其他输出不往前端送。
 * <p>只有成功或失败的阶段才带结果；运行中、等待中、被跳过的阶段为 null。字段约定见步骤执行器（测试、代码扫描）。</p>
 */
final class PipelineStageReports {

    static final String PREFIX = "report.";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> INT_KEYS = new HashSet<>(Arrays.asList("total", "passed", "failed", "skipped", "files"));
    private static final Set<String> BOOL_KEYS = new HashSet<>(Arrays.asList("truncated", "reportsMissing"));
    /** 值是 JSON 数组的键：测试的失败用例、代码扫描未通过的门禁条件 */
    private static final Set<String> LIST_KEYS = new HashSet<>(Arrays.asList("failedCases", "gateConditions"));

    private PipelineStageReports() {
    }

    /** 阶段的结果；没有时返回 null */
    static Map<String, Object> of(BuildJobStage stage) {
        if (stage == null) {
            return null;
        }
        String status = stage.getStatus();
        if (!"SUCCESS".equals(status) && !"FAILURE".equals(status)) {
            return null;
        }
        return fromOutputJson(stage.getOutputData());
    }

    static Map<String, Object> fromOutputJson(String json) {
        Map<String, String> outputs = PipelineStepOutputs.parse(json);
        if (outputs.isEmpty()) {
            return null;
        }
        Map<String, Object> report = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : outputs.entrySet()) {
            String key = entry.getKey();
            if (key == null || !key.startsWith(PREFIX) || key.length() == PREFIX.length()) {
                continue;
            }
            String name = key.substring(PREFIX.length());
            report.put(name, convert(name, entry.getValue()));
        }
        if (report.isEmpty()) {
            return null;
        }
        // 测试结果的数字字段总是出现（没有报告时为 null），前端不用区分「没有这个键」
        if ("test".equals(report.get("kind"))) {
            for (String intKey : INT_KEYS) {
                report.putIfAbsent(intKey, null);
            }
        }
        return report;
    }

    private static Object convert(String name, String value) {
        if (INT_KEYS.contains(name)) {
            if (value == null || value.trim().isEmpty()) {
                return null;
            }
            try {
                return Integer.valueOf(value.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (BOOL_KEYS.contains(name)) {
            return "true".equalsIgnoreCase(value);
        }
        if (LIST_KEYS.contains(name)) {
            if (value == null || value.trim().isEmpty()) {
                return Collections.emptyList();
            }
            try {
                List<Map<String, Object>> cases = MAPPER.readValue(value, new TypeReference<List<Map<String, Object>>>() {});
                return cases != null ? cases : Collections.emptyList();
            } catch (Exception e) {
                return Collections.emptyList();
            }
        }
        return value;
    }
}
