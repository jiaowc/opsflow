package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.step.StepExecutionResult;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static com.opsflow.integration.pipeline.step.impl.StepTestSupport.WORKSPACE;
import static com.opsflow.integration.pipeline.step.impl.StepTestSupport.ok;
import static com.opsflow.integration.pipeline.step.impl.StepTestSupport.params;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 渲染模版步骤：解析步骤时留下的「服务类型以模版为准」提示要打在步骤日志开头。
 */
class RenderTemplateServiceTypeNoticeTest {

    private static final String SERVICE_TEMPLATE = "kind: Service\nspec:\n  type: ${serviceType}\n";

    private StepExecutionResult run(String... kv) {
        NodeCommandHelper helper = mock(NodeCommandHelper.class);
        when(helper.describeBuildNode(any())).thenReturn("build-1");
        when(helper.resolveBuildNodeId(any())).thenReturn(3L);
        when(helper.runOnBuildNode(any(), anyString(), eq(WORKSPACE))).thenReturn(ok(""));
        RenderTemplateStepExecutor executor = new RenderTemplateStepExecutor();
        ReflectionTestUtils.setField(executor, "nodeCommandHelper", helper);
        return executor.execute("render_template", params(kv), StepTestSupport.context());
    }

    @Test
    void noticeIsLoggedFirst() {
        StepExecutionResult result = run(
                "serviceTemplateContent", SERVICE_TEMPLATE,
                "serviceType", "ClusterIP",
                "serviceTypeNotice", "步骤配置里的 serviceType=NodePort 未生效");

        assertTrue(result.getSuccess());
        assertTrue(result.getLog().startsWith("提示: 步骤配置里的 serviceType=NodePort 未生效\n"), result.getLog());
        assertTrue(result.getLog().contains("type: ClusterIP"), result.getLog());
    }

    @Test
    void noNoticeNoExtraLine() {
        StepExecutionResult result = run("serviceTemplateContent", SERVICE_TEMPLATE, "serviceType", "ClusterIP");

        assertTrue(result.getSuccess());
        assertFalse(result.getLog().contains("提示:"), result.getLog());
    }
}
