package com.opsflow.integration.pipeline.step.impl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 从「拉取代码」抽出的 Git 同步命令：生成的命令与抽出前逐字相同 */
class GitSyncCommandTest {

    @Test
    void branchWithCredentialIsUnchanged() {
        String expected = "set -e; CRED=$(umask 077; mktemp); trap 'rm -f \"$CRED\"' EXIT; "
                + "cat > \"$CRED\" <<'__OPSFLOW_GIT_CRED_EOF__'\nhttps://u:t@git.example.com\n__OPSFLOW_GIT_CRED_EOF__\n"
                + "mkdir -p \"$HOME/w\"; "
                + "if [ ! -d \"$HOME/w/a\"/.git ]; then rm -rf \"$HOME/w/a\" && git -c credential.helper= -c credential.helper=\"store --file=$CRED\" clone --no-checkout -- 'https://git.example.com/a.git' \"$HOME/w/a\"; fi; "
                + "cd \"$HOME/w/a\"; "
                + "git remote set-url -- origin 'https://git.example.com/a.git'; "
                + "rm -f .git/index.lock; "
                + "git -c credential.helper= -c credential.helper=\"store --file=$CRED\" fetch --prune --force --tags origin '+refs/heads/*:refs/remotes/origin/*'; "
                + "git checkout -f -B 'main' 'refs/remotes/origin/main'; "
                + "git reset --hard HEAD; "
                + "git clean -ffd; "
                + "printf 'M=' && git rev-parse HEAD";
        assertEquals(expected, GitSyncCommand.build("https://git.example.com/a.git", "\"$HOME/w/a\"", "\"$HOME/w\"",
                "main", false, "https://u:t@git.example.com", "M="));
    }

    @Test
    void tagWithoutCredential() {
        String c = GitSyncCommand.build("https://g/a.git", "D", "P", "v1.0", true, null, "M=");
        assertEquals(true, c.startsWith("set -e; mkdir -p P; if [ ! -d D/.git ]; then rm -rf D && git clone --no-checkout -- 'https://g/a.git' D; fi; "), c);
        assertEquals(true, c.contains("git checkout -f --detach 'refs/tags/v1.0'; "), c);
    }

    @Test
    void commitIdAndParentPath() {
        assertEquals("abc", GitSyncCommand.extractCommitId("log\nM=abc\n", "M="));
        assertEquals("", GitSyncCommand.extractCommitId(null, "M="));
        assertEquals("~/opsflow/a/dev", GitSyncCommand.parentPath("~/opsflow/a/dev/main"));
        assertEquals(".", GitSyncCommand.parentPath("main"));
    }
}
