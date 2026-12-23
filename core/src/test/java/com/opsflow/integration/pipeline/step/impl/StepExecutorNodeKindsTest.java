package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.integration.pipeline.PipelineNodeKind;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 每个步骤声明自己在哪类节点上执行：分发处据此判断「模版没选节点」，手动运行前的预检查也用它。
 * 构建类在构建节点上执行（render_template 也把清单写在构建节点），部署类用部署节点；通知不需要节点。
 */
class StepExecutorNodeKindsTest {

    private static final EnumSet<PipelineNodeKind> BUILD = EnumSet.of(PipelineNodeKind.BUILD);
    private static final EnumSet<PipelineNodeKind> DEPLOY = EnumSet.of(PipelineNodeKind.DEPLOY);

    @Test
    void buildStepsNeedBuildNode() {
        assertEquals(BUILD, new CheckoutStepExecutor().requiredNodeKinds(), "checkout");
        assertEquals(BUILD, new BuildStepExecutor().requiredNodeKinds(), "build");
        assertEquals(BUILD, new CleanStepExecutor().requiredNodeKinds(), "clean");
        assertEquals(BUILD, new CleanWorkspaceStepExecutor().requiredNodeKinds(), "clean_workspace");
        assertEquals(BUILD, new DockerBuildStepExecutor().requiredNodeKinds(), "docker_build");
        assertEquals(BUILD, new PushImageStepExecutor().requiredNodeKinds(), "push_image");
        assertEquals(BUILD, new RenderTemplateStepExecutor().requiredNodeKinds(), "render_template");
    }

    @Test
    void deployStepsNeedDeployNode() {
        assertEquals(DEPLOY, new DeployStepExecutor().requiredNodeKinds(), "deploy");
        assertEquals(DEPLOY, new CheckDeployStepExecutor().requiredNodeKinds(), "check_deploy");
        assertEquals(DEPLOY, new RollbackStepExecutor().requiredNodeKinds(), "rollback");
    }

    @Test
    void notifyNeedsNoNode() {
        assertEquals(EnumSet.noneOf(PipelineNodeKind.class), new NotifyStepExecutor().requiredNodeKinds());
    }
}
