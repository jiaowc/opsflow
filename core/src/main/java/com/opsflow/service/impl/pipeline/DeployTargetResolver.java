package com.opsflow.service.impl.pipeline;

import com.opsflow.api.dto.PipelineStepDTO;
import com.opsflow.dao.mapper.ClusterMapper;
import com.opsflow.dao.model.Env;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.integration.pipeline.DeployTarget;
import com.opsflow.service.PipelineStepResolveService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

/**
 * 按当前配置算出部署类命令在哪里执行。执行、实例查看、列表显示、运行前检查都从这里取，规则见 {@link DeployTarget}。
 */
@Slf4j
@Component
public class DeployTargetResolver {

    /** 部署类步骤；实例查看、列表显示按这个顺序找步骤指定的节点 */
    private static final List<String> DEPLOY_STEP_TYPES = Arrays.asList("deploy", "check_deploy", "rollback");

    @Autowired
    private ClusterMapper clusterMapper;

    @Autowired
    private PipelineJobSupport support;

    @Autowired
    private PipelineStepResolveService pipelineStepResolveService;

    /**
     * 实际部署到的集群：构建参数里的 clusterId（上线任务指定的集群）优先，否则是环境关联的集群
     */
    public Long effectiveClusterId(Env env, String buildParameters) {
        String override = support.parseBuildParamMap(buildParameters).get("clusterId");
        if (override != null && !override.trim().isEmpty()) {
            try {
                return Long.parseLong(override.trim());
            } catch (NumberFormatException ignore) {
                // 非法值沿用环境的集群
            }
        }
        return env != null ? env.getClusterId() : null;
    }

    /** 集群和流水线模版两级的结果；步骤指定的节点由执行时或调用方按步骤处理 */
    public DeployTarget resolve(Env env, String buildParameters, Pipeline pipeline) {
        Long clusterId = effectiveClusterId(env, buildParameters);
        return DeployTarget.of(clusterId != null ? clusterMapper.selectById(clusterId) : null,
                pipeline != null ? pipeline.getDeployNodeId() : null);
    }

    /** 整条流水线实际部署用的位置：在 {@link #resolve} 之上算上部署步骤单独指定的节点 */
    public DeployTarget resolveForDeployStep(Env env, String buildParameters, Pipeline pipeline) {
        return resolve(env, buildParameters, pipeline).withStepNode(deployStepNodeId(pipeline));
    }

    /**
     * 列表和构建记录里显示的执行位置
     *
     * @param nodeName 节点 ID → 显示名
     */
    public String display(Env env, String buildParameters, Pipeline pipeline, Function<Long, String> nodeName) {
        DeployTarget target = resolveForDeployStep(env, buildParameters, pipeline);
        if (target.isDirect()) {
            return target.describeDirect();
        }
        return target.isNone() && target.isClusterManaged() ? "未选择代理节点" : nodeName.apply(target.getNodeId());
    }

    private Long deployStepNodeId(Pipeline pipeline) {
        // 绝大多数模版没有步骤指定节点，先按文本排除，不必逐条解析步骤
        if (pipeline == null || pipeline.getStepsConfig() == null
                || !pipeline.getStepsConfig().toLowerCase().contains("\"specific\"")) {
            return null;
        }
        try {
            List<PipelineStepDTO> steps = pipelineStepResolveService.resolveSteps(
                    support.parseSteps(pipeline.getStepsConfig()));
            for (String type : DEPLOY_STEP_TYPES) {
                for (PipelineStepDTO step : steps) {
                    if (type.equalsIgnoreCase(step.getStepType()) && !Boolean.FALSE.equals(step.getEnabled())
                            && step.specifiesNode()) {
                        return step.getNodeId();
                    }
                }
            }
        } catch (Exception e) {
            log.warn("解析流水线模版步骤失败，忽略步骤指定的节点: pipelineId={}", pipeline.getId(), e);
        }
        return null;
    }
}
