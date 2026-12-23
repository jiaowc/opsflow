package com.opsflow.service.reference;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.mapper.PipelineStepDefMapper;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.dao.model.PipelineStepDef;
import com.opsflow.service.impl.pipeline.BuildNodeSelector;
import com.opsflow.spi.ResourceReferenceChecker;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * 核心自带的引用检查：流水线模版配置（steps_config 等）对其他资源的引用。
 * <p>流水线模版表很小，读出需要的几列后在 Java 里精确匹配，不用 SQL LIKE：
 * JSON 的空格写法不统一，而且 {@code "stepTemplateId":1} 会误配 {@code 12}。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class PipelineConfigReferenceChecker implements ResourceReferenceChecker {

    private final PipelineMapper pipelineMapper;

    private final PipelineStepDefMapper pipelineStepDefMapper;

    public PipelineConfigReferenceChecker(PipelineMapper pipelineMapper, PipelineStepDefMapper pipelineStepDefMapper) {
        this.pipelineMapper = pipelineMapper;
        this.pipelineStepDefMapper = pipelineStepDefMapper;
    }

    @Override
    public void assertDeletable(String resourceType, Long resourceId) {
        if (STEP_DEF.equals(resourceType)) {
            List<String> names = pipelineNames(p -> PipelineStepRefs.referencesStepDef(p.getStepsConfig(), resourceId));
            if (!names.isEmpty()) {
                throw new BusinessException("该步骤定义仍被 " + names.size() + " 条流水线模版引用："
                        + ReferenceMessages.joinNames(names) + "。请先在这些模版里移除或替换该步骤；"
                        + ReferenceMessages.DISABLE_HINT);
            }
        } else if (PIPELINE_ITEM_TEMPLATE.equals(resourceType)) {
            assertTemplateUnused(resourceId);
        } else if (NODE.equals(resourceType)) {
            List<String> names = pipelineNames(p -> usesNode(p, resourceId));
            if (!names.isEmpty()) {
                // 节点没有启用/停用开关，不提示「改为禁用」
                throw new BusinessException("该节点仍被 " + names.size() + " 条流水线模版使用（构建节点、部署节点或步骤指定的节点）："
                        + ReferenceMessages.joinNames(names) + "。请先在这些模版里改选其他节点");
            }
        }
    }

    /** 流水线模版的构建节点、部署节点或步骤指定节点是否用到这个节点 */
    private static boolean usesNode(Pipeline pipeline, Long nodeId) {
        return BuildNodeSelector.parseBuildNodeIds(pipeline.getBuildNodeIds()).contains(nodeId)
                || nodeId.equals(pipeline.getDeployNodeId())
                || PipelineStepRefs.stepsUseNode(pipeline.getStepsConfig(), nodeId);
    }

    /** 模版被步骤定义（content_config）或流水线步骤参数（覆盖了模版 ID）引用时拒绝 */
    private void assertTemplateUnused(Long templateId) {
        List<String> stepDefs = stepDefNames(d -> PipelineStepRefs.contentConfigReferencesTemplate(d.getContentConfig(), templateId));
        List<String> pipelines = pipelineNames(p -> PipelineStepRefs.referencesTemplate(p.getStepsConfig(), templateId));
        if (stepDefs.isEmpty() && pipelines.isEmpty()) {
            return;
        }
        StringBuilder where = new StringBuilder();
        if (!stepDefs.isEmpty()) {
            where.append(stepDefs.size()).append(" 个步骤定义（").append(ReferenceMessages.joinNames(stepDefs)).append("）");
        }
        if (!pipelines.isEmpty()) {
            if (where.length() > 0) {
                where.append("和 ");
            }
            where.append(pipelines.size()).append(" 条流水线模版（").append(ReferenceMessages.joinNames(pipelines)).append("）");
        }
        throw new BusinessException("该模版仍被 " + where + " 引用。请先在这些步骤或流水线里改选其他模版；"
                + ReferenceMessages.DISABLE_HINT);
    }

    /** 满足条件的步骤定义名字 */
    List<String> stepDefNames(Predicate<PipelineStepDef> matches) {
        List<PipelineStepDef> defs = pipelineStepDefMapper.selectList(new QueryWrapper<PipelineStepDef>()
                .select("id", "name", "content_config")
                .orderByAsc("id"));
        if (defs == null) {
            return java.util.Collections.emptyList();
        }
        return defs.stream().filter(d -> d != null && matches.test(d))
                .map(d -> d.getName() != null ? d.getName() : "#" + d.getId())
                .collect(Collectors.toList());
    }

    /** 满足条件的流水线模版名字 */
    List<String> pipelineNames(Predicate<Pipeline> matches) {
        List<Pipeline> pipelines = pipelineMapper.selectList(new QueryWrapper<Pipeline>()
                .select("id", "name", "steps_config", "build_node_ids", "deploy_node_id")
                .orderByAsc("id"));
        if (pipelines == null) {
            return java.util.Collections.emptyList();
        }
        return pipelines.stream().filter(p -> p != null && matches.test(p))
                .map(p -> p.getName() != null ? p.getName() : "#" + p.getId())
                .collect(Collectors.toList());
    }
}
