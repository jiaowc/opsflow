package com.opsflow.common.util;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JobNumberGeneratorTest {

    @Test
    void concurrentGenerationProducesUniqueNumbers() throws Exception {
        int threads = 8;
        int perThread = 200;
        Set<String> numbers = ConcurrentHashMap.newKeySet();
        CountDownLatch done = new CountDownLatch(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        for (int t = 0; t < threads; t++) {
            pool.execute(() -> {
                for (int i = 0; i < perThread; i++) {
                    numbers.add(JobNumberGenerator.generateBuildJobNumber());
                }
                done.countDown();
            });
        }
        assertTrue(done.await(30, TimeUnit.SECONDS));
        pool.shutdown();
        assertEquals(threads * perThread, numbers.size());
        assertTrue(numbers.stream().allMatch(n -> n.matches("BUILD-\\d{14}-\\d{3}")));
    }

    @Test
    void concurrentGenerationWithCustomPrefixProducesUniqueNumbers() throws Exception {
        int threads = 8;
        int perThread = 200;
        Set<String> numbers = ConcurrentHashMap.newKeySet();
        CountDownLatch done = new CountDownLatch(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        for (int t = 0; t < threads; t++) {
            pool.execute(() -> {
                for (int i = 0; i < perThread; i++) {
                    numbers.add(JobNumberGenerator.generate("TESTCONC"));
                }
                done.countDown();
            });
        }
        assertTrue(done.await(30, TimeUnit.SECONDS));
        pool.shutdown();
        assertEquals(threads * perThread, numbers.size());
        assertTrue(numbers.stream().allMatch(n -> n.matches("TESTCONC-\\d{14}-\\d{3}")));
    }

    /**
     * 两种前缀交替生成时各自计数：同一秒内 A-001、B-001、A-002、B-002，互不占用序号。
     * 每轮用新的前缀（计数从 1 开始）；4 个跨秒时重来一轮，最多 5 轮。
     */
    @Test
    void interleavedPrefixesCountIndependently() {
        for (int round = 0; round < 5; round++) {
            String a = "TESTA" + round;
            String b = "TESTB" + round;
            String a1 = JobNumberGenerator.generate(a);
            String b1 = JobNumberGenerator.generate(b);
            String a2 = JobNumberGenerator.generate(a);
            String b2 = JobNumberGenerator.generate(b);
            String second = a1.substring(a.length() + 1, a.length() + 15);
            if (!(b1.contains(second) && a2.contains(second) && b2.contains(second))) {
                continue;
            }
            assertEquals(a + "-" + second + "-001", a1);
            assertEquals(b + "-" + second + "-001", b1);
            assertEquals(a + "-" + second + "-002", a2);
            assertEquals(b + "-" + second + "-002", b2);
            return;
        }
        throw new AssertionError("连续 5 轮都跨秒");
    }

    /** BUILD 的格式不变，且走的是 BUILD 前缀的计数 */
    @Test
    void buildJobNumberKeepsFormat() {
        String n = JobNumberGenerator.generateBuildJobNumber();
        assertTrue(n.matches("BUILD-\\d{14}-\\d{3}"), n);
    }

    @Test
    void blankPrefixIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> JobNumberGenerator.generate(" "));
        assertThrows(IllegalArgumentException.class, () -> JobNumberGenerator.generate(null));
    }
}
