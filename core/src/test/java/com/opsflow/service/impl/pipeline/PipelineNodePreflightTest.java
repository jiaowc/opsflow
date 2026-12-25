package com.opsflow.service.impl.pipeline;

import com.opsflow.api.dto.PipelineStepDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.step.StepExecutor;
import com.opsflow.integration.pipeline.step.impl.CheckoutStepExecutor;
import com.opsflow.integration.pipeline.step.impl.DeployStepExecutor;
import com.opsflow.integration.pipeline.step.impl.NotifyStepExecutor;
import com.opsflow.service.PipelineStepResolveService;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * 手动运行（新建任务、点「运行」）前检查模版：步骤需要的节点没选时直接提示，不生成构建记录。
 */
class PipelineNodePreflightTest {

    private PipelineNodePreflight preflight;
    private NodeCommandHelper nodeCommandHelper;
    private PipelineJobSupport support;
    private Pipeline pipeline;

    @BeforeEach
    void setUp() throws Exception {
        nodeCommandHelper = new NodeCommandHelper();
        preflight = new PipelineNodePreflight();
        ReflectionTestUtils.setField(preflight, "nodeCommandHelper", nodeCommandHelper);
        MockInjector.inject(preflight);
        List<StepExecutor> executors = Arrays.asList(
                new CheckoutStepExecutor(), new DeployStepExecutor(), new NotifyStepExecutor());
        ReflectionTestUtils.setField(preflight, "stepExecutors", executors);
        support = MockInjector.field(preflight, "support");
        ReflectionTestUtils.setField(preflight, "deployTargetResolver", MockInjector.inject(new DeployTargetResolver()));
        PipelineStepResolveService resolve = MockInjector.field(preflight, "pipelineStepResolveService");
        when(resolve.resolveSteps(any())).thenAnswer(inv -> inv.getArgument(0));

        pipeline = new Pipeline();
        pipeline.setId(5L);
        pipeline.setName("backend-pipeline");
        pipeline.setStepsConfig("[]");
    }

    private void steps(PipelineStepDTO... steps) throws Exception {
        when(support.parseSteps(anyString())).thenReturn(Arrays.asList(steps));
    }

    private static PipelineStepDTO step(String type) {
        PipelineStepDTO s = new PipelineStepDTO();
        s.setStepType(type);
        s.setStepName(type);
        return s;
    }

    @Test
    void missingBuildNodeIsRejectedWithTemplateName() throws Exception {
        steps(step("checkout"), step("notify"));

        BusinessException e = assertThrows(BusinessException.class, () -> preflight.assertNodesSelected(pipeline, null, null));

        assertEquals("流水线模版「backend-pipeline」没有选择构建节点，不会在平台本机执行。"
                + "请到「CI/CD 配置 → 流水线模版」编辑该模版，选择构建节点后重试", e.getMessage());
    }

    @Test
    void missingDeployNodeIsRejected() throws Exception {
        pipeline.setBuildNodeIds("3");
        steps(step("checkout"), step("deploy"));

        BusinessException e = assertThrows(BusinessException.class, () -> preflight.assertNodesSelected(pipeline, null, null));

        assertEquals(true, e.getMessage().contains("没有选择部署节点"), e.getMessage());
    }

    @Test
    void selectedNodesPass() throws Exception {
        pipeline.setBuildNodeIds("3,4");
        pipeline.setDeployNodeId(5L);
        steps(step("checkout"), step("deploy"), step("notify"));

        assertDoesNotThrow(() -> preflight.assertNodesSelected(pipeline, null, null));
    }

    @Test
    void stepWithSpecificNodePasses() throws Exception {
        PipelineStepDTO checkout = step("checkout");
        checkout.setNodeSelection("specific");
        checkout.setNodeId(7L);
        steps(checkout);

        assertDoesNotThrow(() -> preflight.assertNodesSelected(pipeline, null, null));
    }

    @Test
    void disabledStepsAndNotifyNeedNoNode() throws Exception {
        PipelineStepDTO checkout = step("checkout");
        checkout.setEnabled(false);
        steps(checkout, step("notify"));

        assertDoesNotThrow(() -> preflight.assertNodesSelected(pipeline, null, null));
    }

    @Test
    void allowLocalExecutionSkipsCheck() throws Exception {
        nodeCommandHelper.setAllowLocalExecution(true);
        steps(step("checkout"), step("deploy"));

        assertDoesNotThrow(() -> preflight.assertNodesSelected(pipeline, null, null));
    }
}
