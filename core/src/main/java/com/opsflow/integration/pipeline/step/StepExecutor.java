package com.opsflow.integration.pipeline.step;

import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.PipelineNodeKind;

import java.util.Collections;
import java.util.Set;

/**
 * Pipeline步骤执行器接口
 */
public interface StepExecutor {
    
    /**
     * 执行步骤
     * 
     * @param stepType 步骤类型
     * @param stepParams 步骤参数
     * @param context 执行上下文
     * @return 执行结果
     */
    StepExecutionResult execute(String stepType, java.util.Map<String, String> stepParams, PipelineExecutionContext context);
    
    /**
     * 是否支持该步骤类型
     * 
     * @param stepType 步骤类型
     * @return 是否支持
     */
    boolean supports(String stepType);

    /**
     * 步骤在哪类节点上执行（构建 / 部署）。模版里没选对应节点时，分发处直接判失败、不调用本执行器，
     * 手动运行前的预检查也据此提示。默认不需要节点（如通知）。
     */
    default Set<PipelineNodeKind> requiredNodeKinds() {
        return Collections.emptySet();
    }
}


