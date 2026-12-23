package com.opsflow.integration.pipeline.report;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JUnit XML 汇总：按 testcase 计数（failure/error 算失败，skipped 算跳过），兼容 testsuite/testsuites 和嵌套；
 * 带 DOCTYPE 的文件一律拒绝（防 XXE），坏文件只计数不中断；失败用例最多 20 条、每条消息最多 1KB。
 */
class JUnitReportParserTest {

    private static byte[] xml(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static final String SUREFIRE = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<testsuite name=\"com.demo.OrderServiceTest\" tests=\"4\" failures=\"1\" errors=\"1\" skipped=\"1\">\n"
            + "  <testcase name=\"ok\" classname=\"com.demo.OrderServiceTest\" time=\"0.1\"/>\n"
            + "  <testcase name=\"createOrder\" classname=\"com.demo.OrderServiceTest\">\n"
            + "    <failure message=\"expected:&lt;200&gt; but was:&lt;500&gt;\" type=\"AssertionError\">stack</failure>\n"
            + "  </testcase>\n"
            + "  <testcase name=\"boom\" classname=\"com.demo.OrderServiceTest\"><error type=\"NPE\">java.lang.NullPointerException\n at x</error></testcase>\n"
            + "  <testcase name=\"later\" classname=\"com.demo.OrderServiceTest\"><skipped/></testcase>\n"
            + "</testsuite>";

    @Test
    void surefireCountsByTestcase() {
        JUnitSummary s = new JUnitSummary();
        assertTrue(JUnitReportParser.parseInto(s, "TEST-a.xml", xml(SUREFIRE)));
        assertEquals(4, s.getTotal());
        assertEquals(1, s.getPassed());
        assertEquals(2, s.getFailed());
        assertEquals(1, s.getSkipped());
        assertEquals(1, s.getFiles());
        assertEquals("com.demo.OrderServiceTest", s.getFailedCases().get(0).getSuite());
        assertEquals("createOrder", s.getFailedCases().get(0).getName());
        assertEquals("expected:<200> but was:<500>", s.getFailedCases().get(0).getMessage());
        assertEquals("java.lang.NullPointerException", s.getFailedCases().get(1).getMessage(), "没有 message 属性时取正文第一行");
    }

    @Test
    void nestedSuitesLikePytestAndJest() {
        String pytest = "<testsuites><testsuite name=\"pytest\"><testcase classname=\"tests.test_api\" name=\"test_health\"/>"
                + "<testcase classname=\"tests.test_api\" name=\"test_login\"><failure message=\"assert 401 == 200\"/></testcase>"
                + "</testsuite></testsuites>";
        String jest = "<testsuites name=\"jest\"><testsuite name=\"a\"><testsuite name=\"inner\">"
                + "<testcase classname=\"a b\" name=\"c\"/></testsuite></testsuite></testsuites>";
        JUnitSummary s = new JUnitSummary();
        assertTrue(JUnitReportParser.parseInto(s, "p.xml", xml(pytest)));
        assertTrue(JUnitReportParser.parseInto(s, "j.xml", xml(jest)));
        assertEquals(3, s.getTotal());
        assertEquals(1, s.getFailed());
        assertEquals(2, s.getFiles());
        assertEquals("tests.test_api", s.getFailedCases().get(0).getSuite());
    }

    @Test
    void doctypeIsRejected() {
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"
                + "<testsuite><testcase name=\"a\" classname=\"&x;\"><failure message=\"&x;\"/></testcase></testsuite>";
        JUnitSummary s = new JUnitSummary();
        assertFalse(JUnitReportParser.parseInto(s, "evil.xml", xml(xxe)));
        assertEquals(0, s.getTotal());
        assertEquals(0, s.getFiles());
        assertEquals(1, s.getBadFiles());
    }

    @Test
    void brokenFileIsCountedNotThrown() {
        JUnitSummary s = new JUnitSummary();
        assertFalse(JUnitReportParser.parseInto(s, "bad.xml", xml("<testsuite><testcase name=")));
        assertFalse(JUnitReportParser.parseInto(s, "html.xml", xml("<html><body>not junit</body></html>")));
        assertEquals(2, s.getBadFiles());
        assertEquals(0, s.getTotal());
    }

    @Test
    void failedCasesAreCappedAndMessagesCut() {
        StringBuilder b = new StringBuilder("<testsuite>");
        for (int i = 0; i < 25; i++) {
            b.append("<testcase classname=\"C\" name=\"t").append(i).append("\"><failure message=\"")
                    .append("x".repeat(3000)).append("\"/></testcase>");
        }
        b.append("</testsuite>");
        JUnitSummary s = new JUnitSummary();
        JUnitReportParser.parseInto(s, "many.xml", xml(b.toString()));
        assertEquals(25, s.getFailed());
        assertEquals(JUnitSummary.MAX_FAILED_CASES, s.getFailedCases().size());
        assertTrue(s.isTruncated());
        assertEquals(JUnitSummary.MAX_MESSAGE_CHARS, s.getFailedCases().get(0).getMessage().length());
    }

    @Test
    void reportDataWithAndWithoutReports() {
        JUnitSummary s = new JUnitSummary();
        JUnitReportParser.parseInto(s, "TEST-a.xml", xml(SUREFIRE));
        Map<String, String> data = s.toReportData("warn", false);
        assertEquals("test", data.get("report.kind"));
        assertEquals("warn", data.get("report.mode"));
        assertEquals("4", data.get("report.total"));
        assertEquals("2", data.get("report.failed"));
        assertEquals("1", data.get("report.files"));
        assertEquals("false", data.get("report.reportsMissing"));
        assertEquals("false", data.get("report.truncated"));
        assertTrue(data.get("report.failedCases").startsWith("[{\"suite\":\"com.demo.OrderServiceTest\",\"name\":\"createOrder\""),
                data.get("report.failedCases"));

        Map<String, String> none = new JUnitSummary().toReportData("fail", true);
        assertNull(none.get("report.total"), "没有报告时不写数字");
        assertEquals("0", none.get("report.files"));
        assertEquals("true", none.get("report.reportsMissing"));
    }
}
