package com.opsflow.common.util;

import com.opsflow.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 副本数的取值顺序：流水线任务 → 环境默认 → 1；校验范围 0 ~ 100 */
class ReplicasTest {

    @Test
    void taskValueWins() {
        Replicas.Resolved r = Replicas.resolve(5, 3);
        assertEquals(5, r.getValue());
        assertEquals(Replicas.SOURCE_TASK, r.getSource());
    }

    @Test
    void taskZeroIsAValueNotEmpty() {
        Replicas.Resolved r = Replicas.resolve(0, 3);
        assertEquals(0, r.getValue());
        assertEquals(Replicas.SOURCE_TASK, r.getSource());
    }

    @Test
    void emptyTaskFollowsEnv() {
        Replicas.Resolved r = Replicas.resolve(null, 3);
        assertEquals(3, r.getValue());
        assertEquals(Replicas.SOURCE_ENV, r.getSource());
    }

    @Test
    void bothEmptyMeansOne() {
        Replicas.Resolved r = Replicas.resolve(null, null);
        assertEquals(1, r.getValue());
        assertEquals(Replicas.SOURCE_DEFAULT, r.getSource());
    }

    @Test
    void outOfRangeStoredValueIsSkipped() {
        assertEquals(Replicas.SOURCE_ENV, Replicas.resolve(500, 2).getSource());
        assertEquals(Replicas.SOURCE_DEFAULT, Replicas.resolve(-1, 101).getSource());
    }

    @Test
    void validateRange() {
        assertNull(Replicas.validate(null, "副本数"));
        assertEquals(0, Replicas.validate(0, "副本数"));
        assertEquals(100, Replicas.validate(100, "副本数"));
        assertThrows(BusinessException.class, () -> Replicas.validate(101, "副本数"));
        assertThrows(BusinessException.class, () -> Replicas.validate(-1, "副本数"));
    }

    @Test
    void parseLegacyString() {
        assertEquals(3, Replicas.parse(" 3 "));
        assertNull(Replicas.parse(""));
        assertNull(Replicas.parse("abc"));
        assertNull(Replicas.parse("1000"));
    }
}
