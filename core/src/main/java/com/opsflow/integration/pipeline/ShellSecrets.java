package com.opsflow.integration.pipeline;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 把密钥（Git 凭据、SonarQube Token 等）交给构建节点上的命令时的公共写法，以及输出脱敏。
 * <ul>
 *   <li>密钥写进 {@code umask 077} 下 mktemp 建的临时文件（600），用 quoted heredoc 写入，不会展开 {@code $}、反引号；
 *       {@code trap ... EXIT} 保证成功、失败都删除；</li>
 *   <li>命令回显、应用日志里只出现变量名，不出现密钥本身；</li>
 *   <li>{@link #mask} 把输出里出现的密钥替换成 {@code ***}，防止被测工具或扫描器把它打印出来。</li>
 * </ul>
 * <p>同一条命令里只能用一次（trap EXIT 会被后一次覆盖）。</p>
 * <p>已知限制：SSH 执行时整段命令（含 heredoc 正文）是远端 shell 的参数，执行期间同一台节点上的其他用户
 * 用 ps 可能看到；构建节点应专用。</p>
 */
public final class ShellSecrets {

    public static final String MASK = "***";

    /** 环境变量名 */
    private static final Pattern ENV_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final String SECRET_FILE_VAR = "OPSFLOW_SECRET_FILE";

    private ShellSecrets() {
    }

    /**
     * 建一个只有当前用户能读的临时文件并写入内容，文件路径放在 shell 变量 {@code var} 里，退出时删除。
     *
     * @param var       保存文件路径的 shell 变量名
     * @param content   文件内容（单行或多行，原样写入）
     * @param delimiter heredoc 分隔符，不能作为整行出现在 content 里
     */
    public static String secretFile(String var, String content, String delimiter) {
        requireEnvName(var);
        return var + "=$(umask 077; mktemp); trap 'rm -f \"$" + var + "\"' EXIT; "
            + "cat > \"$" + var + "\" <<'" + delimiter + "'\n"
            + content + "\n"
            + delimiter + "\n";
    }

    /**
     * 把密钥读进环境变量 {@code envName}（export），随后删除临时文件。生成的是命令前缀，后面直接接用户命令。
     *
     * @throws IllegalArgumentException 变量名不合法，或密钥为空、含换行
     */
    public static String exportSecretEnv(String envName, String value) {
        requireEnvName(envName);
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException("密钥为空");
        }
        if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("密钥不能含换行");
        }
        return secretFile(SECRET_FILE_VAR, value, NodeCommandHelper.heredocDelimiter(value))
            + "export " + envName + "=\"$(cat \"$" + SECRET_FILE_VAR + "\")\"; rm -f \"$" + SECRET_FILE_VAR + "\"; ";
    }

    /** 把 text 里出现的密钥替换成 ***（长的先替换，避免一个密钥是另一个的前缀时漏掉后半段） */
    public static String mask(String text, Collection<String> secrets) {
        if (text == null || text.isEmpty() || secrets == null || secrets.isEmpty()) {
            return text;
        }
        List<String> ordered = new ArrayList<>();
        for (String secret : secrets) {
            if (secret != null && !secret.isEmpty()) {
                ordered.add(secret);
            }
        }
        ordered.sort(Comparator.comparingInt(String::length).reversed());
        String masked = text;
        for (String secret : ordered) {
            masked = masked.replace(secret, MASK);
        }
        return masked;
    }

    private static void requireEnvName(String name) {
        if (name == null || !ENV_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("变量名不合法: " + name);
        }
    }
}
