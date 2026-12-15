package com.opsflow.integration.pipeline.impl;

import com.opsflow.api.dto.PipelineStepDTO;
import com.opsflow.integration.pipeline.StepDefaultTimeout;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 执行时步骤仍没有超时（没经过步骤解析的步骤）：用配置的默认值，不再是 60 秒；填了的照用 */
class NativePipelineExecutorDefaultTimeoutTest {

    private static int resolve(NativePipelineExecutor executor, Integer timeoutSeconds) {
        PipelineStepDTO step = new PipelineStepDTO();
        step.setTimeoutSeconds(timeoutSeconds);
        Integer v = ReflectionTestUtils.invokeMethod(executor, "resolveStepTimeout", step);
        return v;
    }

    @Test
    void missingTimeoutUsesTheDefault() {
        NativePipelineExecutor executor = new NativePipelineExecutor();
        assertEquals(3600, resolve(executor, null));
        ReflectionTestUtils.setField(executor, "stepDefaultTimeout", new StepDefaultTimeout(1800));
        assertEquals(1800, resolve(executor, null));
        assertEquals(60, resolve(executor, 60));
    }
}
