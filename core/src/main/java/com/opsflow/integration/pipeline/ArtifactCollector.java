package com.opsflow.integration.pipeline;

import java.util.regex.Pattern;

/**
 * 「后端构建」的收集产物：构建成功后在构建节点上选出本服务的 jar，拷到约定位置（如 {@code target/app.jar}），
 * 交给「后端镜像制作」打进镜像。
 * <p>
 * 选择规则（服务的「构建产物」）：
 * <ul>
 *   <li>以 {@code .jar} 结尾：相对仓库根的 jar 路径，可含 {@code *}，必须恰好匹配 1 个；</li>
 *   <li>其他值：模块目录，在 {@code <目录>/target/*.jar} 里找，必须恰好 1 个；</li>
 *   <li>留空：在整个仓库的 {@code * /target/*.jar} 里找。只有 1 个就用它；多个时只有 1 个可运行的 jar
 *       （Spring Boot 的 BOOT-INF/ 或清单里有 Main-Class）就用它；仍有多个，或者都不是可运行的 jar 时报错并列出候选，
 *       不按大小猜。认 Spring Boot jar 只用 grep；读清单要 unzip 或 jar（PATH 里没有时也找 $JAVA_HOME/bin/jar），
 *       都没有时只认 Spring Boot jar。</li>
 * </ul>
 * 三种方式都排除 sources / javadoc / tests / test-sources / original-* 和输出文件本身。
 * </p>
 * <p>生成的是 POSIX sh 命令（构建节点用 /bin/sh 或 SSH 默认 shell 执行），失败时输出一行
 * {@link #ERROR_MARK} 开头的原因，由 {@link #extractError} 取出作为步骤的错误信息。</p>
 */
public final class ArtifactCollector {

    /** 失败原因行的前缀 */
    public static final String ERROR_MARK = "[收集产物失败] ";

    public static final int MAX_PATH_LENGTH = 300;

    /** 构建产物允许的字符：拼进命令时只放开 *，其余不含空白、引号、$ 等 shell 特殊字符 */
    private static final Pattern ARTIFACT_PATH = Pattern.compile("[A-Za-z0-9._/*-]+");
    private static final Pattern OUTPUT_PATH = Pattern.compile("[A-Za-z0-9._/-]+\\.jar");

    private static final String HOW_TO_FIX = "请在「服务管理 → 编辑服务 → 构建产物」填写模块目录（如 ruoyi-auth）或 jar 路径";

    private ArtifactCollector() {
    }

    /**
     * 规整服务的「构建产物」：去掉首尾空白和末尾的 /，留空返回 null。
     *
     * @throws IllegalArgumentException 含不允许的字符、绝对路径、..、超长
     */
    public static String normalizeArtifactPath(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String value = raw.trim();
        while (value.length() > 1 && value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.length() > MAX_PATH_LENGTH) {
            throw new IllegalArgumentException("构建产物不能超过 " + MAX_PATH_LENGTH + " 个字符");
        }
        if (!ARTIFACT_PATH.matcher(value).matches() || value.startsWith("/") || hasParentSegment(value)) {
            throw new IllegalArgumentException("构建产物只能是仓库内的相对路径（字母、数字和 . _ - / *），"
                    + "不能以 / 开头，不能含 ..：" + raw.trim());
        }
        return value;
    }

    /**
     * 规整「收集产物到」：仓库内的相对 jar 路径，不能有通配符。
     *
     * @throws IllegalArgumentException 不合规
     */
    public static String normalizeOutput(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (!OUTPUT_PATH.matcher(value).matches() || value.startsWith("/") || hasParentSegment(value)) {
            throw new IllegalArgumentException("收集产物到的位置应是仓库内的相对 jar 路径，如 target/app.jar：" + value);
        }
        return value;
    }

    private static boolean hasParentSegment(String value) {
        for (String part : value.split("/")) {
            if ("..".equals(part)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 生成收集产物的命令，在工作目录（仓库根）执行。
     *
     * @param artifactPath 已规整的构建产物，null 表示自动选择
     * @param output       已规整的输出位置
     */
    public static String buildCommand(String artifactPath, String output) {
        StringBuilder sh = new StringBuilder();
        sh.append("set -e\n")
          .append("out=").append(quote(output)).append('\n')
          .append("fail() { echo ").append(quote(ERROR_MARK)).append("\"$1\"; exit 1; }\n")
          .append("strip() { sed 's#^\\./##'; }\n")
          .append("names() { awk 'NF{n++; if(n<=10) s=s (n>1?\"、\":\"\") $0} END{if(n>10) s=s \" 等 \" n \" 个\"; print s}'; }\n")
          .append("count() { printf '%s\\n' \"$1\" | grep -c . || true; }\n")
          .append("tool=''; jarbin=''\n")
          .append("if command -v unzip >/dev/null 2>&1; then tool=unzip;")
          .append(" elif command -v jar >/dev/null 2>&1; then tool=jar; jarbin=jar;")
          .append(" elif [ -n \"${JAVA_HOME:-}\" ] && [ -x \"$JAVA_HOME/bin/jar\" ]; then tool=jar; jarbin=\"$JAVA_HOME/bin/jar\"; fi\n")
          // Spring Boot fat jar 里有 BOOT-INF/：zip 的文件名不压缩，直接 grep 就能认出，不依赖 unzip / jar；
          // 其他可运行 jar 看清单里的 Main-Class，要用 unzip 或 jar 读出清单
          .append("isexec() {\n")
          .append("  LC_ALL=C grep -qa 'BOOT-INF/' \"$1\" && return 0\n")
          .append("  case \"$tool\" in\n")
          .append("    unzip) unzip -p \"$1\" META-INF/MANIFEST.MF 2>/dev/null | grep -qi '^Main-Class:' ;;\n")
          .append("    jar) d=$(mktemp -d) || return 1; abs=\"$PWD/$1\"; r=1;")
          .append(" (cd \"$d\" && \"$jarbin\" xf \"$abs\" META-INF/MANIFEST.MF) >/dev/null 2>&1 || true;")
          .append(" grep -qi '^Main-Class:' \"$d/META-INF/MANIFEST.MF\" 2>/dev/null && r=0; rm -rf \"$d\"; return $r ;;\n")
          .append("    *) return 1 ;;\n")
          .append("  esac\n")
          .append("}\n");

        if (artifactPath == null) {
            sh.append("found=$(find . -type f -path '*/target/*.jar' ! -path '*/target/docker-context/*'")
              .append(EXCLUDE_NAMES).append(" ! -path \"./$out\" | strip | LC_ALL=C sort)\n")
              .append("n=$(count \"$found\")\n")
              .append("[ \"$n\" -gt 0 ] || fail '没有找到构建产物（*/target/*.jar），请确认构建命令产出了 jar'\n")
              .append("if [ \"$n\" -eq 1 ]; then\n")
              .append("  sel=$found\n")
              .append("else\n")
              .append("  ex=$(printf '%s\\n' \"$found\" | while IFS= read -r f; do [ -n \"$f\" ] && isexec \"$f\" && echo \"$f\"; done || true)\n")
              .append("  e=$(count \"$ex\")\n")
              .append("  if [ \"$e\" -eq 1 ]; then\n")
              .append("    sel=$ex\n")
              .append("  elif [ \"$e\" -eq 0 ] && [ -z \"$tool\" ]; then\n")
              .append("    fail \"仓库里有 $n 个 jar：$(printf '%s\\n' \"$found\" | names)，都不是 Spring Boot jar；")
              .append("构建节点没有 unzip 或 jar 命令，读不了清单里的 Main-Class，无法判断哪个是可运行的 jar。")
              .append(HOW_TO_FIX).append("\"\n")
              .append("  elif [ \"$e\" -eq 0 ]; then\n")
              .append("    fail \"仓库里有 $n 个 jar，但都不是可运行的 jar（Spring Boot 或清单里有 Main-Class）：")
              .append("$(printf '%s\\n' \"$found\" | names)。").append(HOW_TO_FIX).append("\"\n")
              .append("  else\n")
              .append("    fail \"仓库里有 $e 个可运行的 jar：$(printf '%s\\n' \"$ex\" | names)，无法确定本服务用哪一个。")
              .append(HOW_TO_FIX).append("\"\n")
              .append("  fi\n")
              .append("fi\n");
        } else if (artifactPath.endsWith(".jar")) {
            String label = "构建产物「" + artifactPath + "」";
            boolean wildcard = artifactPath.contains("*");
            // 校验过只含 [A-Za-z0-9._/*-]，不加引号才能展开 *
            sh.append("found=$(for f in ").append(artifactPath).append("; do [ -f \"$f\" ] || continue;");
            if (wildcard) {
                sh.append(" case \"${f##*/}\" in (*-sources.jar|*-javadoc.jar|*-tests.jar|*-test-sources.jar|original-*) continue ;; esac;");
            }
            sh.append(" echo \"$f\"; done | LC_ALL=C sort)\n")
              .append("n=$(count \"$found\")\n")
              .append("[ \"$n\" -gt 0 ] || fail \"").append(label).append("没有匹配到文件，请确认路径或构建是否成功\"\n")
              .append("[ \"$n\" -eq 1 ] || fail \"").append(label).append("匹配到 $n 个 jar：")
              .append("$(printf '%s\\n' \"$found\" | names)，请写到具体文件\"\n")
              .append("sel=$found\n");
        } else {
            String label = "构建产物「" + artifactPath + "」";
            sh.append("[ -d ").append(quote(artifactPath)).append(" ] || fail \"").append(label)
              .append("目录不存在，请确认模块目录（相对仓库根）\"\n")
              .append("found=$(find ").append(quote("./" + artifactPath + "/target"))
              .append(" -maxdepth 1 -type f -name '*.jar'").append(EXCLUDE_NAMES)
              .append(" ! -path \"./$out\" 2>/dev/null | strip | LC_ALL=C sort || true)\n")
              .append("n=$(count \"$found\")\n")
              .append("[ \"$n\" -gt 0 ] || fail \"").append(label).append("下没有找到 jar（查找 ")
              .append(artifactPath).append("/target/*.jar），请确认模块目录或构建是否成功\"\n")
              .append("[ \"$n\" -eq 1 ] || fail \"").append(label).append("匹配到 $n 个 jar：")
              .append("$(printf '%s\\n' \"$found\" | names)，请写到具体文件\"\n")
              .append("sel=$found\n");
        }

        sh.append("if [ \"$sel\" != \"$out\" ]; then mkdir -p \"$(dirname \"$out\")\"; cp -f \"$sel\" \"$out\"; fi\n")
          .append("echo \"选用 jar: $sel -> $out\"\n")
          .append("ls -lh \"$out\"\n");
        return sh.toString();
    }

    private static final String EXCLUDE_NAMES = " ! -name '*-sources.jar' ! -name '*-javadoc.jar' ! -name '*-tests.jar'"
            + " ! -name '*-test-sources.jar' ! -name 'original-*.jar'";

    /**
     * 从命令输出里取失败原因（最后一行 {@link #ERROR_MARK} 开头的内容）。
     *
     * @return 原因；没有时返回 null
     */
    public static String extractError(String output) {
        if (output == null) {
            return null;
        }
        String reason = null;
        for (String line : output.split("\\r?\\n")) {
            int idx = line.indexOf(ERROR_MARK);
            if (idx >= 0) {
                reason = line.substring(idx + ERROR_MARK.length()).trim();
            }
        }
        return reason == null || reason.isEmpty() ? null : reason;
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }
}
