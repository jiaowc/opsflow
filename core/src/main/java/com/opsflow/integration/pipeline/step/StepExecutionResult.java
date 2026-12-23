package com.opsflow.integration.pipeline.step;

import lombok.Data;

/**
 * 步骤执行结果
 */
@Data
public class StepExecutionResult {
    
    /**
     * 是否成功
     */
    private Boolean success;
    
    /**
     * 错误消息
     */
    private String errorMessage;
    
    /**
     * 输出数据（传递给后续步骤）
     */
    private java.util.Map<String, String> outputData;
    
    /**
     * 执行日志
     */
    private String log;

    /**
     * 展示用的结果摘要（如测试通过/失败数、质量门禁结果），key 统一以 {@code report.} 开头。
     * 成功和失败时都会保存到阶段输出，但不合并给后续步骤当输入。
     */
    private java.util.Map<String, String> reportData;
}


