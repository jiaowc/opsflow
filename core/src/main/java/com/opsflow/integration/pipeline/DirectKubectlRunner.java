package com.opsflow.integration.pipeline;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.integration.k8s.K8sCredentialService;
import com.opsflow.integration.ssh.BoundedOutputBuffer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 在 OpsFlow 本机执行 kubectl 脚本（集群直连、集群检测和实例查看的本机执行）。
 * <p>子进程不继承平台的环境变量（里面可能有数据库密码、主密钥）；kubeconfig 和脚本写在仅属主可读的临时目录里，
 * 不出现在进程参数中，正常结束、失败、超时强杀后都由这里删除。</p>
 */
@Slf4j
@Component
public class DirectKubectlRunner {

    /** 子进程能拿到的平台环境变量，其余一律不传 */
    private static final List<String> PASSED_ENV = Arrays.asList("PATH", "HOME", "LANG", "LC_ALL", "TZ");

    /** 连不上集群时脚本的退出码 */
    private static final int EXIT_UNREACHABLE = 97;

    /**
     * 先花最多 10 秒确认能连上集群，连不上就不执行后面的命令。只把网络问题判为连不上，
     * 证书、权限等错误留给后面的命令照原样报出来。
     */
    private static final String PROBE = "OPSFLOW_PROBE=$(kubectl get --raw=/version --request-timeout=10s 2>&1) || case \"$OPSFLOW_PROBE\" in\n"
            + "  *x509*) ;;\n"
            + "  *'Unable to connect to the server'*|*'was refused'*|*'dial tcp'*|*'deadline exceeded'*|*'Client.Timeout'*|*'no route to host'*)\n"
            + "    printf '%s\\n' \"$OPSFLOW_PROBE\" | tail -n 1; exit " + EXIT_UNREACHABLE + ";;\n"
            + "esac\n";

    private static final String USE_PROXY_NODE = "在「集群管理」把该集群的连接方式改为「通过代理节点」";

    @Autowired
    private K8sCredentialService k8sCredentialService;

    private Map<String, String> platformEnv = System.getenv();

    /** 用集群自己关联的 kubeconfig 执行；取不到时报错，不用别的 kubeconfig 代替 */
    public NodeCommandHelper.CommandResult runOnCluster(Long clusterId, String clusterName, String script,
                                                        int timeoutMs, Consumer<String> lineListener,
                                                        int keepHeadBytes, int keepTailBytes) {
        String kubeconfig = k8sCredentialService.requireClusterKubeconfig(clusterId, clusterName);
        return execute(kubeconfig, clusterName, PROBE + script, timeoutMs, lineListener, keepHeadBytes, keepTailBytes);
    }

    /** 用给定的 kubeconfig 执行，先确认能连上集群 */
    public NodeCommandHelper.CommandResult run(String kubeconfig, String clusterName, String script, int timeoutMs) {
        return runWithoutProbe(kubeconfig, clusterName, PROBE + script, timeoutMs);
    }

    /** 用给定的 kubeconfig 执行，不检查能否连上（如只看 kubectl 版本） */
    public NodeCommandHelper.CommandResult runWithoutProbe(String kubeconfig, String clusterName, String script,
                                                           int timeoutMs) {
        return execute(kubeconfig, clusterName, script, timeoutMs, null,
                BoundedOutputBuffer.DEFAULT_HEAD_BYTES, BoundedOutputBuffer.DEFAULT_TAIL_BYTES);
    }

    private NodeCommandHelper.CommandResult execute(String kubeconfig, String clusterName, String script,
                                                    int timeoutMs, Consumer<String> lineListener,
                                                    int keepHeadBytes, int keepTailBytes) {
        String cluster = clusterName != null ? "集群「" + clusterName + "」" : "集群";
        LocalKubeconfigPolicy.check(kubeconfig, cluster, USE_PROXY_NODE);
        if (!kubectlInstalled()) {
            throw new BusinessException("OpsFlow 所在机器的 PATH 里没有 kubectl，不能直连" + cluster
                    + "。请在这台机器上安装 kubectl，或" + USE_PROXY_NODE);
        }
        Path dir = null;
        try {
            dir = Files.createTempDirectory("opsflow-kubectl-",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            Path config = writePrivate(dir.resolve("kubeconfig"), kubeconfig);
            Path scriptFile = writePrivate(dir.resolve("script.sh"), script);

            ProcessBuilder builder = new ProcessBuilder("/bin/sh", scriptFile.toString());
            builder.directory(dir.toFile());
            builder.redirectInput(new File("/dev/null"));
            Map<String, String> env = builder.environment();
            env.clear();
            for (String name : PASSED_ENV) {
                if (platformEnv.get(name) != null) {
                    env.put(name, platformEnv.get(name));
                }
            }
            env.put("KUBECONFIG", config.toString());

            log.info("在 OpsFlow 本机直连{}执行 kubectl", cluster);
            NodeCommandHelper.CommandResult result = NodeCommandHelper.runProcess(
                    builder, timeoutMs, lineListener, keepHeadBytes, keepTailBytes);
            if (result.getExitCode() == EXIT_UNREACHABLE) {
                String reason = result.getOutput() != null ? result.getOutput().trim() : "";
                result.setClusterUnreachable(true);
                result.setErrorMessage("OpsFlow 所在机器连不上" + cluster + (reason.isEmpty() ? "" : "：" + reason)
                        + "。请检查 kubeconfig 里的集群地址和网络；OpsFlow 不能直接访问该集群时，可" + USE_PROXY_NODE);
            }
            return result;
        } catch (IOException e) {
            throw new BusinessException("准备直连" + cluster + "的临时文件失败: " + e.getMessage(), e);
        } finally {
            deleteQuietly(dir);
        }
    }

    private boolean kubectlInstalled() {
        String path = platformEnv.get("PATH");
        return path != null && Arrays.stream(path.split(File.pathSeparator))
                .filter(dir -> !dir.isEmpty())
                .map(dir -> new File(dir, "kubectl"))
                .anyMatch(file -> file.isFile() && file.canExecute());
    }

    private static Path writePrivate(Path file, String content) throws IOException {
        Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        return Files.write(file, content.getBytes(StandardCharsets.UTF_8), StandardOpenOption.WRITE);
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) {
            return;
        }
        for (Path path : new Path[]{dir.resolve("kubeconfig"), dir.resolve("script.sh"), dir}) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException e) {
                log.warn("删除直连集群的临时文件失败，请手动删除: {}", path, e);
            }
        }
    }
}
