package com.opsflow.service.impl.pipeline;

import com.opsflow.api.dto.PipelineStepDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.PipelineNodeKind;
import com.opsflow.integration.pipeline.step.StepExecutor;
import com.opsflow.service.PipelineStepResolveService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 手动运行（新建任务、点「运行」）前检查流水线模版：步骤需要的构建 / 部署节点没选时直接提示，不生成构建记录。
 * Git 推送、定时触发不走这里，照常生成记录，执行时按同样的规则失败。
 */
@Slf4j
@Component
public class PipelineNodePreflight {

    @Autowired
    private NodeCommandHelper nodeCommandHelper;

    @Autowired
    private List<StepExecutor> stepExecutors;

    @Autowired
    private PipelineStepResolveService pipelineStepResolveService;

    @Autowired
    private PipelineJobSupport support;

    public void assertNodesSelected(Pipeline pipeline) {
        if (pipeline == null || nodeCommandHelper.isAllowLocalExecution()) {
            return;
        }
        List<PipelineStepDTO> steps;
        try {
            steps = pipelineStepResolveService.resolveSteps(support.parseSteps(pipeline.getStepsConfig()));
        } catch (Exception e) {
            // 步骤配置解析不了时不在这里拦，交给执行时按原逻辑报错
            log.warn("预检查解析流水线模版步骤失败，跳过节点检查: pipelineId={}", pipeline.getId(), e);
            return;
        }
        boolean hasBuildNode = !BuildNodeSelector.parseBuildNodeIds(pipeline.getBuildNodeIds()).isEmpty();
        boolean hasDeployNode = pipeline.getDeployNodeId() != null;
        for (PipelineNodeKind kind : PipelineNodeKind.values()) {
            boolean selected = kind == PipelineNodeKind.BUILD ? hasBuildNode : hasDeployNode;
            if (!selected && anyStepNeeds(steps, kind)) {
                throw new BusinessException(NodeCommandHelper.missingNodeMessage(pipeline.getName(), kind));
            }
        }
    }

    private boolean anyStepNeeds(List<PipelineStepDTO> steps, PipelineNodeKind kind) {
        for (PipelineStepDTO step : steps == null ? Collections.<PipelineStepDTO>emptyList() : steps) {
            if (Boolean.FALSE.equals(step.getEnabled()) || specifiesNode(step)) {
                continue;
            }
            if (requiredKinds(step.getStepType()).contains(kind)) {
                return true;
            }
        }
        return false;
    }

    /** 步骤单独指定了节点：构建、部署都在该节点上执行 */
    private static boolean specifiesNode(PipelineStepDTO step) {
        return "specific".equalsIgnoreCase(step.getNodeSelection()) && step.getNodeId() != null;
    }

    private Set<PipelineNodeKind> requiredKinds(String stepType) {
        if (stepExecutors != null) {
            for (StepExecutor executor : stepExecutors) {
                if (executor.supports(stepType)) {
                    return executor.requiredNodeKinds();
                }
            }
        }
        return Collections.emptySet();
    }
}
