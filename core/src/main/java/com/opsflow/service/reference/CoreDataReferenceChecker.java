package com.opsflow.service.reference;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.PipelineViewMapper;
import com.opsflow.dao.mapper.ServiceMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.PipelineView;
import com.opsflow.dao.model.Service;
import com.opsflow.spi.ResourceReferenceChecker;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 核心自带的引用检查：业务数据（流水线视图、流水线构建记录、服务等）对环境、组件等资源的引用。
 * <p>构建记录也算引用：删掉后历史任务、重建、回滚都会悬空，与流水线模版的删除规则一致，不再使用的改为禁用。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CoreDataReferenceChecker implements ResourceReferenceChecker {

    private final BuildJobMapper buildJobMapper;

    private final PipelineViewMapper pipelineViewMapper;

    private final ServiceMapper serviceMapper;

    public CoreDataReferenceChecker(BuildJobMapper buildJobMapper, PipelineViewMapper pipelineViewMapper,
                                    ServiceMapper serviceMapper) {
        this.buildJobMapper = buildJobMapper;
        this.pipelineViewMapper = pipelineViewMapper;
        this.serviceMapper = serviceMapper;
    }

    @Override
    public void assertDeletable(String resourceType, Long resourceId) {
        if (ENV.equals(resourceType)) {
            List<String> uses = new ArrayList<>();
            long views = count(pipelineViewMapper.selectCount(new QueryWrapper<PipelineView>().eq("env_id", resourceId)));
            if (views > 0) {
                uses.add(views + " 个流水线视图");
            }
            long jobs = count(buildJobMapper.selectCount(new QueryWrapper<BuildJob>().eq("env_id", resourceId)));
            if (jobs > 0) {
                uses.add(jobs + " 条流水线构建记录");
            }
            if (!uses.isEmpty()) {
                throw new BusinessException("该环境仍被 " + String.join("、", uses) + " 引用，不能删除；"
                        + ReferenceMessages.DISABLE_HINT);
            }
        } else if (SERVICE.equals(resourceType)) {
            long jobs = count(buildJobMapper.selectCount(new QueryWrapper<BuildJob>().eq("service_id", resourceId)));
            if (jobs > 0) {
                throw new BusinessException("该服务仍被 " + jobs + " 条流水线构建记录引用，不能删除；"
                        + ReferenceMessages.DISABLE_HINT);
            }
        } else if (COMPONENT.equals(resourceType)) {
            List<Service> services = serviceMapper.selectList(new QueryWrapper<Service>()
                    .select("id", "name").eq("component_id", resourceId).orderByAsc("id"));
            if (services != null && !services.isEmpty()) {
                List<String> names = services.stream().map(Service::getName).collect(Collectors.toList());
                throw new BusinessException("该组件仍被 " + services.size() + " 个服务用作 Git 组件："
                        + ReferenceMessages.joinNames(names) + "。请先在这些服务里改选其他组件；"
                        + ReferenceMessages.DISABLE_HINT);
            }
        }
    }

    private static long count(Long value) {
        return value == null ? 0 : value;
    }
}
