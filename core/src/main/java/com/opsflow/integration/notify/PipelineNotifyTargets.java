package com.opsflow.integration.notify;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.api.dto.PipelineNotifyTargetDTO;
import com.opsflow.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 流水线模版「结果通知」的读写：和 {@code pipeline.notify_config} 里的 JSON 互转。核心只存取，发送由扩展负责。 */
@Slf4j
public final class PipelineNotifyTargets {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private PipelineNotifyTargets() {
    }

    /** 读不出来时按没设置处理，不影响流水线 */
    public static List<PipelineNotifyTargetDTO> parse(String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyList();
        }
        try {
            List<PipelineNotifyTargetDTO> targets = MAPPER.readValue(json, new TypeReference<List<PipelineNotifyTargetDTO>>() {});
            return targets != null ? targets : Collections.emptyList();
        } catch (Exception e) {
            log.warn("流水线模版的结果通知设置读取失败，按没设置处理: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    /** 校验并转成 JSON；没带（null）返回 null 表示不改，空列表返回 {@code []} 表示清空 */
    public static String toJson(List<PipelineNotifyTargetDTO> targets) {
        if (targets == null) {
            return null;
        }
        Set<Long> seen = new HashSet<>();
        List<PipelineNotifyTargetDTO> normalized = new ArrayList<>();
        for (PipelineNotifyTargetDTO target : targets) {
            if (target == null || target.getChannelId() == null) {
                throw new BusinessException("结果通知里有一行没选通知机器人");
            }
            if (!seen.add(target.getChannelId())) {
                throw new BusinessException("结果通知里同一个通知机器人只能选一次");
            }
            boolean onSuccess = Boolean.TRUE.equals(target.getOnSuccess());
            boolean onFailure = Boolean.TRUE.equals(target.getOnFailure());
            if (!onSuccess && !onFailure) {
                throw new BusinessException("结果通知的成功、失败至少勾选一个");
            }
            PipelineNotifyTargetDTO copy = new PipelineNotifyTargetDTO();
            copy.setChannelId(target.getChannelId());
            copy.setOnSuccess(onSuccess);
            copy.setOnFailure(onFailure);
            copy.setMentionOnFailure(onFailure && Boolean.TRUE.equals(target.getMentionOnFailure()));
            normalized.add(copy);
        }
        try {
            return MAPPER.writeValueAsString(normalized);
        } catch (Exception e) {
            throw new IllegalStateException("结果通知设置序列化失败", e);
        }
    }
}
