package com.opsflow.spi;

/**
 * 删除核心资源前，检查扩展自己的数据是否还引用它。可以有多个实现。
 * <p>删除入口通过 {@link com.opsflow.service.reference.ResourceDeletionGuard}（早期的项目、流水线模版删除直接注入列表）按顺序调用所有实现：
 * 核心自带的实现（检查核心自己的表）排在最前，扩展的实现在后。被引用时由实现抛出
 * {@link com.opsflow.common.exception.BusinessException}，消息直接展示给用户。</p>
 */
public interface ResourceReferenceChecker {

    /** 项目，id 为 project.id */
    String PROJECT = "project";
    /** 流水线模版，id 为 pipeline.id */
    String PIPELINE_TEMPLATE = "pipeline_template";
    /** 步骤定义，id 为 pipeline_step_def.id */
    String STEP_DEF = "step_def";
    /** Dockerfile / Deployment / Service 模版，id 为 pipeline_template.id */
    String PIPELINE_ITEM_TEMPLATE = "pipeline_item_template";
    /** 构建 / 部署节点，id 为 build_node.id */
    String NODE = "node";
    /** 环境，id 为 env.id */
    String ENV = "env";

    /** Git / 镜像仓库等组件（服务关联的 Git 组件） */
    String COMPONENT = "component";

    /** 服务（流水线构建记录引用） */
    String SERVICE = "service";

    void assertDeletable(String resourceType, Long resourceId);
}
