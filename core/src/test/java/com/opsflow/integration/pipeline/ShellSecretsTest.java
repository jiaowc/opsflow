package com.opsflow.integration.pipeline;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 密钥传给构建节点的公共写法：写进 600 权限的临时文件（quoted heredoc，不展开变量），
 * 再读进环境变量；输出里出现的密钥替换成 ***。
 */
class ShellSecretsTest {

    @Test
    void secretFileUsesUmaskTempFileTrapAndQuotedHeredoc() {
        assertEquals("CRED=$(umask 077; mktemp); trap 'rm -f \"$CRED\"' EXIT; "
                        + "cat > \"$CRED\" <<'__EOF__'\nline\n__EOF__\n",
                ShellSecrets.secretFile("CRED", "line", "__EOF__"));
    }

    @Test
    void exportEnvReadsTheFileThenDeletesIt() {
        String setup = ShellSecrets.exportSecretEnv("SONAR_TOKEN", "squ$abc'def");
        assertTrue(setup.startsWith("OPSFLOW_SECRET_FILE=$(umask 077; mktemp); trap 'rm -f \"$OPSFLOW_SECRET_FILE\"' EXIT; "), setup);
        assertTrue(setup.contains("<<'__OPSFLOW_EOF__'\nsqu$abc'def\n__OPSFLOW_EOF__\n"), "原样写入，不展开 $、不拼引号: " + setup);
        assertTrue(setup.endsWith("export SONAR_TOKEN=\"$(cat \"$OPSFLOW_SECRET_FILE\")\"; rm -f \"$OPSFLOW_SECRET_FILE\"; "), setup);
    }

    @Test
    void exportEnvRejectsBadNameAndMultilineValue() {
        assertThrows(IllegalArgumentException.class, () -> ShellSecrets.exportSecretEnv("BAD NAME", "x"));
        assertThrows(IllegalArgumentException.class, () -> ShellSecrets.exportSecretEnv("TOKEN", "a\nb"));
        assertThrows(IllegalArgumentException.class, () -> ShellSecrets.exportSecretEnv("TOKEN", ""));
    }

    @Test
    void maskReplacesEverySecretOccurrence() {
        assertEquals("token=*** and *** end",
                ShellSecrets.mask("token=abc12345 and abc12345 end", Arrays.asList("abc12345")));
        assertEquals("a *** b ***", ShellSecrets.mask("a s1-long b s2-long", Arrays.asList("s1-long", "s2-long", null, "")));
        assertEquals("keep", ShellSecrets.mask("keep", Collections.emptyList()));
        assertEquals(null, ShellSecrets.mask(null, Arrays.asList("x")));
    }

    @Test
    void longerSecretIsMaskedFirst() {
        assertEquals("***", ShellSecrets.mask("abcdef", Arrays.asList("abc", "abcdef")));
    }

    @Test
    void runOnBuildNodeMasksStreamedLogOutputAndError() {
        NodeCommandHelper helper = new NodeCommandHelper();
        helper.setAllowLocalExecution(true);
        PipelineExecutionContext context = new PipelineExecutionContext();
        List<String> chunks = new ArrayList<>();
        context.setStageListener(new PipelineStageListener() {
            @Override
            public void onStageStart(int stepOrder, String stepType, String stepName) {
            }

            @Override
            public void onStageLog(int stepOrder, String chunk) {
                chunks.add(chunk);
            }

            @Override
            public void onStageComplete(int stepOrder, boolean success, String log, String errorMessage, long durationMs) {
            }
        });
        context.setCurrentStepOrder(1);
        context.setStepTimeoutSeconds(20);

        NodeCommandHelper.CommandResult result = helper.runOnBuildNode(context,
                "echo using tok-ABC123; echo bad tok-ABC123 >&2; exit 2", null, Arrays.asList("tok-ABC123"));

        String log = String.join("", chunks);
        assertFalse(result.isSuccess());
        assertTrue(log.contains("using ***"), log);
        assertFalse(log.contains("tok-ABC123"), log);
        assertFalse(String.valueOf(result.getOutput()).contains("tok-ABC123"), result.getOutput());
        assertFalse(String.valueOf(result.getErrorMessage()).contains("tok-ABC123"), result.getErrorMessage());
    }
}
