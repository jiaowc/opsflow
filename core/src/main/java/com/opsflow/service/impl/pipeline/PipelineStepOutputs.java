package com.opsflow.service.impl.pipeline;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 步骤输出（{@code build_job_stage.output_data}）的存取：成功后存成 JSON，从后续步骤重新运行时读回来。
 * key 名含 password / token / secret 的不存。
 */
final class PipelineStepOutputs {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String[] SECRET_KEY_PARTS = {"password", "token", "secret"};

    private PipelineStepOutputs() {
    }

    static boolean isSecretKey(String key) {
        String lower = key.toLowerCase(Locale.ROOT);
        for (String part : SECRET_KEY_PARTS) {
            if (lower.contains(part)) {
                return true;
            }
        }
        return false;
    }

    /** 转成 JSON 保存；去掉空 key、空值和密码类字段，没有输出时为 {@code "{}"} */
    static String toJson(Map<String, String> outputs) {
        Map<String, String> kept = new TreeMap<>();
        if (outputs != null) {
            for (Map.Entry<String, String> entry : outputs.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null && !isSecretKey(entry.getKey())) {
                    kept.put(entry.getKey(), entry.getValue());
                }
            }
        }
        try {
            return MAPPER.writeValueAsString(kept);
        } catch (Exception e) {
            return "{}";
        }
    }

    /** 读回保存的输出；为空或格式不对时返回空 Map */
    static Map<String, String> parse(String json) {
        if (json == null || json.trim().isEmpty()) {
            return Collections.emptyMap();
        }
        try {
            Map<String, String> map = MAPPER.readValue(json, new TypeReference<LinkedHashMap<String, String>>() {});
            return map != null ? map : Collections.emptyMap();
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }
}
