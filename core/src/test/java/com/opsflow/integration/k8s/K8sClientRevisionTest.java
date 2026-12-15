package com.opsflow.integration.k8s;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 回滚目标版本：只有正数才是指定 revision，null、0、负数都回滚到上一版本；
 * 提示文字和命令必须一致，不能命令回滚到上一版本、提示却写「revision 0」。
 */
class K8sClientRevisionTest {

    @Test
    void nonPositiveRevisionMeansPrevious() {
        for (Integer revision : new Integer[]{null, 0, -1}) {
            assertNull(K8sClient.effectiveRevision(revision), String.valueOf(revision));
            assertEquals("上一版本", K8sClient.describeRevision(revision), String.valueOf(revision));
        }
        assertEquals(3, K8sClient.effectiveRevision(3));
        assertEquals("revision 3", K8sClient.describeRevision(3));
    }

    @Test
    void commandAddsToRevisionOnlyForPositiveRevision() {
        K8sClient client = new K8sClient();
        List<String> base = Arrays.asList("kubectl", "rollout", "undo", "deployment/order", "-n", "dev");

        assertEquals(base, client.rollbackCommand("dev", "order", null));
        assertEquals(base, client.rollbackCommand("dev", "order", 0));
        assertEquals(base, client.rollbackCommand("dev", "order", -1));

        List<String> withRevision = client.rollbackCommand("dev", "order", 3);
        assertEquals(base.size() + 1, withRevision.size());
        assertEquals("--to-revision=3", withRevision.get(withRevision.size() - 1));
    }
}
