package com.opsflow.web.snapshot;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 接口 JSON 快照的录制和比较：依次请求、把「标题 / 状态码和 Content-Type / 响应正文」拼成文本，和快照文件逐字比较。
 * 带 {@code -Dsnapshot.update=true} 时改为写快照文件（在升级前的版本上生成基线）。
 * 运行时生成的 timestamp 只把数字换成 0（保留格式）；标题含 {@code unstableOrder} 里任一词的响应把对象的键排序后再比
 * （字段名和 getter 对不上的类，Jackson 的输出顺序每次启动可能不同）。
 */
public class SnapshotRecorder {

    private static final Pattern TIMESTAMP = Pattern.compile("(\"timestamp\":\")([^\"]*)(\")");
    private static final ObjectMapper SORTER = new ObjectMapper()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    private final MockMvc mvc;
    private final String[] unstableOrder;
    private final StringBuilder out = new StringBuilder();

    public SnapshotRecorder(MockMvc mvc, String... unstableOrder) {
        this.mvc = mvc;
        this.unstableOrder = unstableOrder;
    }

    public void record(String title, RequestBuilder request) throws Exception {
        MockHttpServletResponse r = mvc.perform(request).andReturn().getResponse();
        String body = r.getContentAsString(StandardCharsets.UTF_8);
        Matcher m = TIMESTAMP.matcher(body);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + m.group(2).replaceAll("[0-9]", "0") + m.group(3)));
        }
        m.appendTail(sb);
        String text = sb.toString();
        for (String u : unstableOrder) {
            if (title.contains(u) && text.startsWith("{")) {
                text = "(键已排序) " + SORTER.writeValueAsString(SORTER.readValue(text, Object.class));
                break;
            }
        }
        out.append("### ").append(title).append('\n')
                .append(r.getStatus()).append(' ').append(r.getContentType()).append('\n')
                .append(text).append("\n\n");
    }

    /** snapshot：相对模块目录的快照文件路径 */
    public void compare(String snapshot) throws Exception {
        String actual = out.toString();
        Path file = Paths.get(snapshot);
        if (Boolean.getBoolean("snapshot.update")) {
            Files.createDirectories(file.getParent());
            Files.write(file, actual.getBytes(StandardCharsets.UTF_8));
            return;
        }
        if (!Files.exists(file)) {
            fail("缺少快照 " + snapshot + "，在升级前的版本上用 -Dsnapshot.update=true 生成");
        }
        String expected = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        if (expected.equals(actual)) {
            return;
        }
        Path got = Paths.get("target", file.getFileName().toString().replace(".txt", ".actual.txt"));
        Files.createDirectories(got.getParent());
        Files.write(got, actual.getBytes(StandardCharsets.UTF_8));
        List<String> e = List.of(expected.split("\n", -1));
        List<String> a = List.of(actual.split("\n", -1));
        int i = 0;
        while (i < Math.min(e.size(), a.size()) && e.get(i).equals(a.get(i))) {
            i++;
        }
        String section = "";
        for (int j = Math.min(i, e.size() - 1); j >= 0; j--) {
            if (e.get(j).startsWith("### ")) {
                section = e.get(j);
                break;
            }
        }
        assertEquals(i < e.size() ? e.get(i) : "<结束>", i < a.size() ? a.get(i) : "<结束>",
                "接口 JSON 和快照不一致（第 " + (i + 1) + " 行，" + section + "）；完整输出在 " + got.toAbsolutePath());
    }
}
