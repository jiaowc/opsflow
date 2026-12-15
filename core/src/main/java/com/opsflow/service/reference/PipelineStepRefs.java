package com.opsflow.service.reference;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.api.dto.PipelineStepDTO;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 读取流水线模版 steps_config 里引用的其他资源（步骤定义、节点、模版）。
 * <p>与执行时的解析不同：停用的步骤也算引用（以后重新启用还会用到）；JSON 不合法时当作没有引用，
 * 这样的流水线运行时本来就会失败，不应该反过来挡住删除。</p>
 */
public final class PipelineStepRefs {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    /** 步骤参数里引用 Dockerfile / Deployment / Service 模版的键 → 显示名 */
    public static final Map<String, String> TEMPLATE_ID_KEYS;

    static {
        Map<String, String> keys = new LinkedHashMap<>();
        keys.put("dockerfileTemplateId", "Dockerfile 模版");
        keys.put("deploymentTemplateId", "Deployment 模版");
        keys.put("serviceTemplateId", "Service 模版");
        TEMPLATE_ID_KEYS = Collections.unmodifiableMap(keys);
    }

    private PipelineStepRefs() {
    }

    /**
     * 解析全部步骤（含停用的）。
     *
     * @param stepsConfig pipeline.steps_config
     * @return 步骤列表；为空或不是合法 JSON 时返回空列表
     */
    public static List<PipelineStepDTO> parseAll(String stepsConfig) {
        if (stepsConfig == null || stepsConfig.trim().isEmpty()) {
            return Collections.emptyList();
        }
        try {
            List<PipelineStepDTO> steps = MAPPER.readValue(stepsConfig, new TypeReference<List<PipelineStepDTO>>() { });
            return steps == null ? Collections.emptyList() : steps;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    /** 是否有步骤引用了这个步骤定义 */
    public static boolean referencesStepDef(String stepsConfig, Long stepDefId) {
        return parseAll(stepsConfig).stream()
                .anyMatch(step -> step != null && Objects.equals(step.getStepTemplateId(), stepDefId));
    }

    /** 是否有步骤在 parameters 里引用了这个模版（Dockerfile / Deployment / Service） */
    public static boolean referencesTemplate(String stepsConfig, Long templateId) {
        return parseAll(stepsConfig).stream()
                .anyMatch(step -> step != null && paramsReferenceTemplate(step.getParameters(), templateId));
    }

    /** 步骤定义 content_config 是否引用了这个模版 */
    public static boolean contentConfigReferencesTemplate(String contentConfig, Long templateId) {
        if (contentConfig == null || contentConfig.trim().isEmpty()) {
            return false;
        }
        try {
            Map<String, Object> config = MAPPER.readValue(contentConfig, new TypeReference<Map<String, Object>>() { });
            if (config == null) {
                return false;
            }
            for (String key : TEMPLATE_ID_KEYS.keySet()) {
                if (sameId(config.get(key), templateId)) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean paramsReferenceTemplate(Map<String, String> params, Long templateId) {
        if (params == null) {
            return false;
        }
        for (String key : TEMPLATE_ID_KEYS.keySet()) {
            if (sameId(params.get(key), templateId)) {
                return true;
            }
        }
        return false;
    }

    /** 参数值（字符串或数字）是否就是这个 ID；非数字按不匹配处理 */
    static boolean sameId(Object value, Long id) {
        if (value == null || id == null) {
            return false;
        }
        try {
            return Long.parseLong(String.valueOf(value).trim()) == id;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** 是否有步骤指定（nodeSelection=specific）了这个节点 */
    public static boolean stepsUseNode(String stepsConfig, Long nodeId) {
        return parseAll(stepsConfig).stream()
                .anyMatch(step -> step != null && "specific".equalsIgnoreCase(step.getNodeSelection())
                        && Objects.equals(step.getNodeId(), nodeId));
    }
}
