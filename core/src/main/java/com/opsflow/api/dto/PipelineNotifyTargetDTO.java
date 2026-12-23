package com.opsflow.api.dto;

import lombok.Data;

/** 流水线模版「结果通知」里的一行：运行结束后把结果发给哪个通知机器人 */
@Data
public class PipelineNotifyTargetDTO {

    /** 通知机器人（外部通道）ID */
    private Long channelId;

    /** 成功时发 */
    private Boolean onSuccess;

    /** 失败时发 */
    private Boolean onFailure;

    /** 失败时 @ 构建人 */
    private Boolean mentionOnFailure;
}
