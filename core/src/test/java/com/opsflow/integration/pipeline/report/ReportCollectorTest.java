package com.opsflow.integration.pipeline.report;

import com.opsflow.integration.pipeline.NodeCommandHelper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 从构建节点取回测试报告：路径规则只接受相对路径和通配，命令在 sh 下可用（不依赖 bash 的 globstar），
 * 每个文件 base64 一行，总量有上限。
 */
class ReportCollectorTest {

    @TempDir
    Path dir;

    private void write(String rel, String content) throws Exception {
        Path p = dir.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.write(p, content.getBytes(StandardCharsets.UTF_8));
    }

    private ReportCollector.Collected collect(List<String> patterns, long maxBytes) {
        NodeCommandHelper.CommandResult r = new NodeCommandHelper()
                .runLocal("sh -c " + NodeCommandHelper.shellQuote(ReportCollector.collectCommand(patterns, maxBytes)),
                        dir.toString(), 20000, null);
        assertTrue(r.isSuccess(), r.getOutput());
        return ReportCollector.parseOutput(r.getOutput());
    }

    @Test
    void patternsAreSplitTrimmedAndValidated() {
        assertEquals(Arrays.asList("**/target/surefire-reports/TEST-*.xml", "reports/junit.xml"),
                ReportCollector.parsePatterns(" **/target/surefire-reports/TEST-*.xml ,\nreports/junit.xml\n\n reports/junit.xml"));
        assertEquals(Collections.emptyList(), ReportCollector.parsePatterns("  "));
        assertThrows(IllegalArgumentException.class, () -> ReportCollector.parsePatterns("/etc/passwd"));
        assertThrows(IllegalArgumentException.class, () -> ReportCollector.parsePatterns("../other/*.xml"));
        assertThrows(IllegalArgumentException.class, () -> ReportCollector.parsePatterns("a/$(rm -rf ~).xml"));
        assertThrows(IllegalArgumentException.class, () -> ReportCollector.parsePatterns("a b.xml"));
    }

    @Test
    void doubleStarMatchesZeroOrMoreDirectories() throws Exception {
        write("target/surefire-reports/TEST-a.xml", "<a/>");
        write("mod1/target/surefire-reports/TEST-b.xml", "<b/>");
        write("mod1/target/surefire-reports/other.txt", "no");
        write("node_modules/x/target/surefire-reports/TEST-c.xml", "<c/>");

        ReportCollector.Collected c = collect(Arrays.asList("**/target/surefire-reports/TEST-*.xml"), 1 << 20);

        assertEquals(2, c.getFiles().size(), c.getFiles().keySet().toString());
        assertEquals("<a/>", new String(c.getFiles().get("./target/surefire-reports/TEST-a.xml"), StandardCharsets.UTF_8));
        assertTrue(c.getFiles().containsKey("./mod1/target/surefire-reports/TEST-b.xml"));
        assertFalse(c.isSizeLimited());
    }

    @Test
    void exactPathAndNoMatch() throws Exception {
        write("reports/junit.xml", "<testsuite/>");
        assertEquals(1, collect(Arrays.asList("reports/junit.xml"), 1 << 20).getFiles().size());
        assertEquals(0, collect(Arrays.asList("build/test-results/*.xml"), 1 << 20).getFiles().size());
    }

    @Test
    void stopsAtSizeLimit() throws Exception {
        write("r/a.xml", "x".repeat(600));
        write("r/b.xml", "y".repeat(600));
        ReportCollector.Collected c = collect(Arrays.asList("r/*.xml"), 1000);
        assertEquals(1, c.getFiles().size());
        assertTrue(c.isSizeLimited());
    }
}
