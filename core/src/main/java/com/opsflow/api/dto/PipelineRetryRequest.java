package com.opsflow.api.dto;

import lombok.Data;

/** 在原记录上从某一步重新运行 */
@Data
public class PipelineRetryRequest {

    /** 从第几步开始（步骤序号，与阶段记录的 stepOrder 一致） */
    private Integer fromStep;
}
