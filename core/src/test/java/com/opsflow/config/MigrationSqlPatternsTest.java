package com.opsflow.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link MigrationSqlPatterns#QUOTED_BODY} 匹配长字符串时不能随长度递归：
 * V2 种子数据里的步骤脚本是几 KB 的长字符串，递归写法在默认 1M 线程栈上就会 StackOverflow（CI 上出现过）。
 */
class MigrationSqlPatternsTest {

    /** 远小于默认 1M，留足余量：递归深度只应和转义字符个数有关，不和字符串长度有关 */
    private static final long SMALL_STACK = 256 * 1024;

    private static final Pattern QUOTED = Pattern.compile("'(" + MigrationSqlPatterns.QUOTED_BODY + ")'");

    @Test
    void matchesEveryLiteralInTheSeedSqlOnASmallStack() throws Exception {
        String sql = StreamUtils.copyToString(
                new ClassPathResource("db/migration/V2__default_data.sql").getInputStream(), StandardCharsets.UTF_8);
        int[] count = new int[1];
        runOnSmallStack(() -> {
            Matcher m = QUOTED.matcher(sql);
            while (m.find()) {
                count[0]++;
            }
        });
        assertTrue(count[0] > 0, "应匹配到 V2 里的字符串");
    }

    @Test
    void matchesAVeryLongLiteralOnASmallStack() throws Exception {
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < 20000; i++) {
            body.append("echo build;\\n");
        }
        String literal = "'" + body + "'";
        AtomicReference<String> got = new AtomicReference<>();
        runOnSmallStack(() -> {
            Matcher m = QUOTED.matcher(literal);
            assertTrue(m.matches());
            got.set(m.group(1));
        });
        assertEquals(body.toString(), got.get());
    }

    @Test
    void keepsEscapedQuotesInsideTheLiteral() throws Exception {
        Matcher m = QUOTED.matcher("'it\\'s ok' , 'next'");
        assertTrue(m.find());
        assertEquals("it\\'s ok", m.group(1));
        assertTrue(m.find());
        assertEquals("next", m.group(1));
    }

    private static void runOnSmallStack(Runnable task) throws Exception {
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread t = new Thread(null, () -> {
            try {
                task.run();
            } catch (Throwable e) {
                error.set(e);
            }
        }, "small-stack-regex", SMALL_STACK);
        t.start();
        t.join();
        assertNull(error.get(), () -> "小栈线程里匹配失败: " + error.get());
    }
}
