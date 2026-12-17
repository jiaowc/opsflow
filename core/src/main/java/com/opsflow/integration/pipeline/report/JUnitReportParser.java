package com.opsflow.integration.pipeline.report;

import lombok.extern.slf4j.Slf4j;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * JUnit XML 报告解析（surefire、Gradle、pytest、jest-junit、go-junit-report、newman 等都输出这种格式）。
 * <ul>
 *   <li>按 {@code testcase} 计数：含 failure / error 算失败，含 skipped 算跳过，其余算通过。
 *       不用 testsuite 上的 tests/failures 属性，避免嵌套套件重复计数；</li>
 *   <li>根节点必须是 testsuite 或 testsuites；</li>
 *   <li>出现 DOCTYPE 的文件一律拒绝，不解析外部实体（防 XXE）；</li>
 *   <li>一个文件解析失败只计入 badFiles，不影响其他文件，也不抛异常。</li>
 * </ul>
 */
@Slf4j
public final class JUnitReportParser {

    private static final XMLInputFactory FACTORY = createFactory();

    private JUnitReportParser() {
    }

    private static XMLInputFactory createFactory() {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, false);
        return factory;
    }

    /** 一个测试用例的解析结果 */
    private static final class CaseResult {
        String suite;
        String name;
        boolean failed;
        boolean skipped;
        String message;
    }

    /**
     * 解析一个报告文件，结果累加进 summary。
     *
     * @return 是否解析成功；失败时只把 summary.badFiles 加一
     */
    public static boolean parseInto(JUnitSummary summary, String fileName, byte[] content) {
        List<CaseResult> cases;
        try {
            cases = parse(content);
        } catch (Exception e) {
            log.debug("测试报告解析失败: {} {}", fileName, e.getMessage());
            summary.setBadFiles(summary.getBadFiles() + 1);
            return false;
        }
        for (CaseResult c : cases) {
            summary.setTotal(summary.getTotal() + 1);
            if (c.failed) {
                summary.setFailed(summary.getFailed() + 1);
                summary.addFailedCase(c.suite, c.name, c.message);
            } else if (c.skipped) {
                summary.setSkipped(summary.getSkipped() + 1);
            } else {
                summary.setPassed(summary.getPassed() + 1);
            }
        }
        summary.setFiles(summary.getFiles() + 1);
        return true;
    }

    private static List<CaseResult> parse(byte[] content) throws XMLStreamException {
        List<CaseResult> cases = new ArrayList<>();
        XMLStreamReader reader = FACTORY.createXMLStreamReader(new ByteArrayInputStream(content));
        try {
            Deque<String> suites = new ArrayDeque<>();
            boolean rootSeen = false;
            CaseResult current = null;
            // 正在读 failure/error 的正文（没有 message 属性时用正文第一行）
            StringBuilder bodyText = null;
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.DTD) {
                    throw new XMLStreamException("测试报告不能带 DOCTYPE");
                }
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String tag = reader.getLocalName();
                    if (!rootSeen) {
                        rootSeen = true;
                        if (!"testsuite".equals(tag) && !"testsuites".equals(tag)) {
                            throw new XMLStreamException("不是 JUnit 报告，根节点是 " + tag);
                        }
                    }
                    if ("testsuite".equals(tag)) {
                        // ArrayDeque 不接受 null：没有 name 的套件记为空串
                        String suiteName = attr(reader, "name");
                        suites.push(suiteName != null ? suiteName : "");
                    } else if ("testcase".equals(tag)) {
                        current = new CaseResult();
                        String classname = attr(reader, "classname");
                        String enclosing = suites.peek();
                        current.suite = classname != null ? classname
                            : (enclosing == null || enclosing.isEmpty() ? null : enclosing);
                        current.name = attr(reader, "name");
                    } else if (current != null && ("failure".equals(tag) || "error".equals(tag))) {
                        current.failed = true;
                        if (current.message == null) {
                            String message = attr(reader, "message");
                            if (message != null && !message.trim().isEmpty()) {
                                current.message = message.trim();
                            } else {
                                bodyText = new StringBuilder();
                            }
                        }
                    } else if (current != null && "skipped".equals(tag)) {
                        current.skipped = true;
                    }
                } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                    if (bodyText != null && bodyText.length() < 8192) {
                        bodyText.append(reader.getText());
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    String tag = reader.getLocalName();
                    if (("failure".equals(tag) || "error".equals(tag)) && bodyText != null && current != null) {
                        current.message = firstLine(bodyText.toString());
                        bodyText = null;
                    } else if ("testcase".equals(tag) && current != null) {
                        cases.add(current);
                        current = null;
                    } else if ("testsuite".equals(tag) && !suites.isEmpty()) {
                        suites.pop();
                    }
                }
            }
            if (!rootSeen) {
                throw new XMLStreamException("空文件");
            }
            return cases;
        } finally {
            reader.close();
        }
    }

    private static String attr(XMLStreamReader reader, String name) {
        String value = reader.getAttributeValue(null, name);
        return value == null || value.isEmpty() ? null : value;
    }

    private static String firstLine(String text) {
        for (String line : text.split("\\r?\\n")) {
            if (!line.trim().isEmpty()) {
                return line.trim();
            }
        }
        return null;
    }
}
