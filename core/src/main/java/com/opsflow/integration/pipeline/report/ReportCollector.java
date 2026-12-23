package com.opsflow.integration.pipeline.report;

import com.opsflow.integration.pipeline.NodeCommandHelper;
import lombok.Data;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 从构建节点取回测试报告文件：在执行目录下按路径规则查找，每个文件输出「标记行 + base64 一行」，
 * 调用方用 captureOnBuildNode 取回后由 {@link #parseOutput} 解出来。
 * <ul>
 *   <li>路径规则只接受相对路径，字符限于字母、数字、{@code ._-/} 和通配符 {@code * ? [ ]}；</li>
 *   <li>{@code **}/ 匹配零层或多层目录（用 find -path 实现，不依赖 bash 的 globstar，sh 下也能用；
 *       因为 find 的 * 能跨目录，规则会略宽，如 {@code **}/junit.xml 也会匹配 myjunit.xml）；</li>
 *   <li>跳过 node_modules 和 .git 目录；最多 500 个文件，总大小超过上限就停止并输出限制标记。</li>
 * </ul>
 */
public final class ReportCollector {

    static final String FILE_MARKER = "__OPSFLOW_REPORT_FILE__";
    static final String LIMIT_MARKER = "__OPSFLOW_REPORT_LIMIT__";
    static final int MAX_FILES = 500;

    private static final Pattern SAFE_PATTERN = Pattern.compile("[A-Za-z0-9._\\-/*?\\[\\]]+");

    private ReportCollector() {
    }

    /** 取回结果：相对执行目录的路径（./ 开头）→ 文件内容 */
    @Data
    public static class Collected {
        private Map<String, byte[]> files = new LinkedHashMap<>();
        /** 总大小超过上限，后面的文件没有取回 */
        private boolean sizeLimited;
    }

    /**
     * 拆分用户填的报告路径（逗号或换行分隔），去掉空项和重复项。
     *
     * @throws IllegalArgumentException 有不合规的路径
     */
    public static List<String> parsePatterns(String raw) {
        Set<String> patterns = new LinkedHashSet<>();
        if (raw == null) {
            return new ArrayList<>();
        }
        for (String part : raw.split("[,\\r\\n]")) {
            String p = part.trim();
            if (p.isEmpty()) {
                continue;
            }
            if (p.startsWith("./")) {
                p = p.substring(2);
            }
            if (!SAFE_PATTERN.matcher(p).matches() || p.startsWith("/") || isParentRef(p)) {
                throw new IllegalArgumentException("测试报告路径只能是相对执行目录的路径，可用字母、数字、._-/ 和通配符 * ? [ ]，当前为: " + part.trim());
            }
            patterns.add(p);
        }
        return new ArrayList<>(patterns);
    }

    private static boolean isParentRef(String p) {
        for (String segment : p.split("/")) {
            if ("..".equals(segment)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 生成在执行目录下查找并输出报告的命令（POSIX sh）。
     *
     * @param patterns 已经过 {@link #parsePatterns} 校验的路径规则
     * @param maxBytes 报告总大小上限（原始字节）
     */
    public static String collectCommand(List<String> patterns, long maxBytes) {
        StringBuilder match = new StringBuilder();
        for (String p : patterns) {
            if (match.length() > 0) {
                match.append(" -o ");
            }
            match.append("-path ").append(NodeCommandHelper.shellQuote("./" + p.replace("**/", "*")));
        }
        return "find . -type f \\( " + match + " \\) -not -path '*/node_modules/*' -not -path '*/.git/*' 2>/dev/null"
            + " | sort | head -n " + MAX_FILES
            + " | { T=0; while IFS= read -r f; do"
            + " S=$(wc -c < \"$f\" | tr -d ' '); T=$((T+S));"
            + " if [ \"$T\" -gt " + maxBytes + " ]; then echo " + LIMIT_MARKER + "; break; fi;"
            + " printf '" + FILE_MARKER + "%s\\n' \"$f\"; base64 < \"$f\" | tr -d '\\n'; echo;"
            + " done; }";
    }

    /** 解析 {@link #collectCommand} 的输出；其他行（如登录提示）忽略 */
    public static Collected parseOutput(String output) {
        Collected collected = new Collected();
        if (output == null || output.isEmpty()) {
            return collected;
        }
        String[] lines = output.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.startsWith(LIMIT_MARKER)) {
                collected.setSizeLimited(true);
            } else if (line.startsWith(FILE_MARKER) && i + 1 < lines.length) {
                String name = line.substring(FILE_MARKER.length());
                try {
                    collected.getFiles().put(name, Base64.getMimeDecoder().decode(lines[i + 1].trim()));
                } catch (IllegalArgumentException e) {
                    // 内容损坏（如输出被截断）：跳过这个文件
                }
                i++;
            }
        }
        return collected;
    }
}
