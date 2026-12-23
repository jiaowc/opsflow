package com.opsflow.integration.pipeline;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 镜像命名空间（Harbor 项目）：环境可单独指定，留空时与以前一样取 K8s 命名空间 → 环境名称 → default */
class ImageNamespaceTest {

    @Test
    void effectivePrefersConfiguredThenK8sNamespaceThenEnvNameThenDefault() {
        assertEquals("ruoyi", ImageNamespace.effective("ruoyi", "ruoyi-test", "test"));
        assertEquals("ruoyi-test", ImageNamespace.effective(null, "ruoyi-test", "test"));
        assertEquals("ruoyi-test", ImageNamespace.effective("  ", " ruoyi-test ", "test"));
        assertEquals("test", ImageNamespace.effective(null, " ", " test "));
        assertEquals("default", ImageNamespace.effective(null, null, null));
    }

    @Test
    void normalizeTrimsAndBlankMeansNotConfigured() {
        assertNull(ImageNamespace.normalize(null));
        assertNull(ImageNamespace.normalize("  "));
        assertEquals("ruoyi", ImageNamespace.normalize(" ruoyi "));
        assertEquals("team.app_1-x", ImageNamespace.normalize("team.app_1-x"));
    }

    @Test
    void normalizeRejectsWhatHarborAndDockerDoNotAccept() {
        StringBuilder tooLong = new StringBuilder("a");
        for (int i = 0; i < 255; i++) {
            tooLong.append('b');
        }
        for (String bad : Arrays.asList("RuoYi", "team/app", "-app", "app-", "a..b", "a b", "a;b", "中文", tooLong.toString())) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ImageNamespace.normalize(bad), bad);
            assertTrue(e.getMessage().startsWith("镜像命名空间"), e.getMessage());
        }
    }
}
