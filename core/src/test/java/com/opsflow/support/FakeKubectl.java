package com.opsflow.support;

import com.opsflow.integration.pipeline.DirectKubectlRunner;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashMap;
import java.util.Map;

/**
 * 假的 kubectl：把每次调用的参数、环境变量、kubeconfig 内容和文件权限记到目录里，不连任何集群。
 */
public final class FakeKubectl {

    public static final String KUBECONFIG = "apiVersion: v1\nkind: Config\nusers:\n- name: u\n  user:\n    token: cluster-7-token\n";

    private final Path dir;

    public FakeKubectl(Path dir) throws Exception {
        this.dir = dir;
        script("");
    }

    /** body 在记录之后执行，可用 "$*" 判断是哪条命令；没有 exit 时成功退出 */
    public FakeKubectl script(String body) throws Exception {
        Path file = dir.resolve("kubectl");
        String record = "#!/bin/sh\nD='" + dir + "'\necho \"$*\" >> \"$D/calls\"\nenv > \"$D/env\"\n"
                + "cat \"$KUBECONFIG\" > \"$D/kubeconfig\"\necho \"$KUBECONFIG\" > \"$D/kubeconfig-path\"\n"
                + "ls -l \"$KUBECONFIG\" | cut -c1-10 > \"$D/kubeconfig-mode\"\n"
                + "case \"$*\" in *'apply -f -'*) cat >> \"$D/applied\";; esac\n";
        Files.write(file, (record + body + "\n").getBytes(StandardCharsets.UTF_8));
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return this;
    }

    /** 让执行类以为平台的环境变量是：能找到这个 kubectl 的 PATH，外加几个不该泄露的密码 */
    public void install(DirectKubectlRunner runner) {
        Map<String, String> env = new HashMap<>();
        env.put("PATH", dir + ":/usr/bin:/bin");
        env.put("HOME", dir.toString());
        env.put("DB_PASSWORD", "db-secret");
        env.put("OPSFLOW_SECRET_KEY", "master-secret");
        env.put("KUBECONFIG", "/root/.kube/machine-default");
        ReflectionTestUtils.setField(runner, "platformEnv", env);
    }

    public String read(String name) throws Exception {
        Path file = dir.resolve(name);
        return Files.exists(file) ? new String(Files.readAllBytes(file), StandardCharsets.UTF_8) : "";
    }

    public Path kubeconfigPath() throws Exception {
        return Path.of(read("kubeconfig-path").trim());
    }
}
