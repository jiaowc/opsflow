package com.opsflow.common.util;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

/**
 * 任务编号生成器：格式为「前缀-yyyyMMddHHmmss-NNN」，同一秒内按序号递增。
 * <p>
 * 每个前缀各自计数（BUILD 和其他前缀互不影响），单实例内不重复；
 * 一秒内超过 999 个时等到下一秒再发。计数在进程内存里，多实例同时生成时不保证唯一。
 */
public class JobNumberGenerator {

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private static final int MAX_SEQ_PER_SECOND = 999;

    private static final String BUILD_PREFIX = "BUILD";

    /** 各前缀最近一次的时间戳和序号；读写都在 generate 的类锁内 */
    private static final Map<String, Counter> COUNTERS = new HashMap<>();

    private static final class Counter {
        private String lastTimestamp = "";
        private int seq;
    }

    private JobNumberGenerator() {
    }

    /**
     * 生成构建任务编号。
     * 格式: BUILD-20231230120000-001
     */
    public static String generateBuildJobNumber() {
        return generate(BUILD_PREFIX);
    }

    /**
     * 按前缀生成编号，同一前缀同一秒内序号递增，不同前缀各自计数。
     * 格式: {prefix}-20231230120000-001
     *
     * @param prefix 编号前缀，如 BUILD；不能为空
     */
    public static synchronized String generate(String prefix) {
        if (prefix == null || prefix.trim().isEmpty()) {
            throw new IllegalArgumentException("编号前缀不能为空");
        }
        Counter counter = COUNTERS.computeIfAbsent(prefix, k -> new Counter());
        String timestamp = LocalDateTime.now().format(FORMATTER);
        if (timestamp.equals(counter.lastTimestamp)) {
            counter.seq++;
            if (counter.seq > MAX_SEQ_PER_SECOND) {
                timestamp = waitNextSecond(timestamp);
                counter.seq = 1;
            }
        } else {
            counter.seq = 1;
        }
        counter.lastTimestamp = timestamp;
        return String.format("%s-%s-%03d", prefix, timestamp, counter.seq);
    }

    private static String waitNextSecond(String current) {
        String timestamp = current;
        while (timestamp.equals(current)) {
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            timestamp = LocalDateTime.now().format(FORMATTER);
        }
        return timestamp;
    }
}
