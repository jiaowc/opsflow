package com.opsflow.api.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/** 构建记录可以从哪些步骤重新运行 */
@Data
public class PipelineRetryOptionsDTO {

    /** 已在原记录上重新运行的次数 */
    private Integer retryCount;

    /** 这条记录能否重新运行（为 false 时看 blockedReason，steps 为空） */
    private boolean retryable;

    /** 记录还在执行或排队中（为 true 时前端不显示重跑按钮） */
    private boolean running;

    /** 整条记录不能重新运行的原因 */
    private String blockedReason;

    /** 默认选中的步骤：失败的那一步，没有失败时为第 1 步 */
    private Integer defaultStep;

    private List<StepOption> steps = new ArrayList<>();

    @Data
    public static class StepOption {
        private Integer order;
        /** 阶段 ID，阶段日志弹窗按它找到对应的步骤 */
        private Long stageId;
        private String name;
        /** 上次的状态：SUCCESS / FAILURE / SKIPPED / PENDING 等 */
        private String status;
        private boolean retryable;
        /** 不能从这一步开始的原因 */
        private String reason;
    }
}
