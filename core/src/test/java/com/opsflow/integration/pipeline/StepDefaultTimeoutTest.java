package com.opsflow.integration.pipeline;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 步骤没填超时时用的默认值（opsflow.pipeline.step-default-timeout-seconds，默认 3600 秒）。
 * 以前写死 60 秒，第一次 Maven 构建要下载依赖，必然超时失败。
 */
class StepDefaultTimeoutTest {

    @Test
    void defaultIsOneHour() {
        assertEquals(3600, StepDefaultTimeout.DEFAULT_SECONDS);
        assertEquals(3600, new StepDefaultTimeout(StepDefaultTimeout.DEFAULT_SECONDS).seconds());
    }

    @Test
    void configuredValueIsUsedWhenStepHasNoTimeout() {
        StepDefaultTimeout timeout = new StepDefaultTimeout(1800);
        assertEquals(1800, timeout.orDefault(null));
        assertEquals(1800, timeout.orDefault(0));
        assertEquals(1800, timeout.orDefault(-5));
    }

    @Test
    void filledTimeoutIsKeptAsIs() {
        StepDefaultTimeout timeout = new StepDefaultTimeout(1800);
        assertEquals(60, timeout.orDefault(60));
        assertEquals(1, timeout.orDefault(1));
        assertEquals(7200, timeout.orDefault(7200));
    }

    @Test
    void invalidConfigFallsBackToOneHour() {
        assertEquals(3600, new StepDefaultTimeout(0).seconds());
        assertEquals(3600, new StepDefaultTimeout(-1).seconds());
    }

    @Test
    void withoutTheComponentTheBuiltInDefaultIsUsed() {
        // 直接 new 出来、没注入组件的地方（如部分单元测试）也不会回到 60 秒
        assertEquals(3600, StepDefaultTimeout.orDefault(null, null));
        assertEquals(90, StepDefaultTimeout.orDefault(null, 90));
        assertEquals(1800, StepDefaultTimeout.orDefault(new StepDefaultTimeout(1800), null));
    }
}
