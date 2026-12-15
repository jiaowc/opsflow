package com.opsflow.service.reference;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReferenceMessagesTest {

    @Test
    void listsAllNamesUpToTheLimit() {
        assertEquals("a、b", ReferenceMessages.joinNames(Arrays.asList("a", "b")));
    }

    @Test
    void truncatesLongListsWithTotalCount() {
        assertEquals("a、b、c、d、e 等 7 个",
                ReferenceMessages.joinNames(Arrays.asList("a", "b", "c", "d", "e", "f", "g")));
    }
}
