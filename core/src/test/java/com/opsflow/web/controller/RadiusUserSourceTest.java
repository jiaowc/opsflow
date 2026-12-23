package com.opsflow.web.controller;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 管理员可以预先建来源为 radius 的账号（关掉自动建号时用） */
class RadiusUserSourceTest {

    @Test
    void radiusIsABuiltInSource() {
        UserControllerTestSupport support = new UserControllerTestSupport();
        assertEquals("radius", ReflectionTestUtils.invokeMethod(support.controller, "normalizeUserSource", " RADIUS "));
    }
}
