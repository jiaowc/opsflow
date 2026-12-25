package com.opsflow.integration.pipeline;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.util.StageErrorSummary;
import com.opsflow.integration.k8s.K8sCredentialService;
import com.opsflow.support.FakeKubectl;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/** 直连集群：在 OpsFlow 本机执行 kubectl 的安全要求和报错 */
class DirectKubectlRunnerTest {

    @TempDir
    Path dir;

    private DirectKubectlRunner runner;
    private K8sCredentialService credentials;
    private FakeKubectl kubectl;

    @BeforeEach
    void setUp() throws Exception {
        runner = MockInjector.inject(new DirectKubectlRunner());
        credentials = MockInjector.field(runner, "k8sCredentialService");
        kubectl = new FakeKubectl(dir);
        kubectl.install(runner);
    }

    private NodeCommandHelper.CommandResult run(String script) {
        return runner.run(FakeKubectl.KUBECONFIG, "local-k8s", script, 10000);
    }

    @Test
    void childProcessGetsOnlyWhitelistedEnvironment() throws Exception {
        assertTrue(run("kubectl get pods").isSuccess());

        String env = kubectl.read("env");
        // 失败信息里不带 env：清空失效时它是整个测试进程的环境变量，会打进 CI 日志
        assertFalse(env.contains("db-secret"), "数据库密码传给了子进程");
        assertFalse(env.contains("master-secret"), "主密钥传给了子进程");
        assertFalse(env.contains("machine-default"), "用了机器默认的 KUBECONFIG");
        assertTrue(env.contains("HOME="), "缺少 HOME");
    }

    @Test
    void usesTheGivenKubeconfigAndRemovesItAfterwards() throws Exception {
        run("kubectl get pods");

        assertEquals(FakeKubectl.KUBECONFIG, kubectl.read("kubeconfig"));
        assertEquals("-rw-------", kubectl.read("kubeconfig-mode").trim(), "仅属主可读写");
        assertFalse(Files.exists(kubectl.kubeconfigPath()));
        assertFalse(Files.exists(kubectl.kubeconfigPath().getParent()));
    }

    @Test
    void kubeconfigIsRemovedAfterTimeoutKill() throws Exception {
        kubectl.script("case \"$*\" in *pods*) sleep 30;; esac");

        NodeCommandHelper.CommandResult result = runner.run(FakeKubectl.KUBECONFIG, "local-k8s", "kubectl get pods", 1500);

        assertFalse(result.isSuccess());
        assertTrue(result.getErrorMessage().contains("超时"), result.getErrorMessage());
        assertFalse(kubectl.read("kubeconfig-path").isEmpty());
        assertFalse(Files.exists(kubectl.kubeconfigPath().getParent()));
    }

    @Test
    void execAndAuthProviderKubeconfigAreRefusedBeforeRunningAnything() throws Exception {
        for (String plugin : new String[]{"exec:\n      command: aws", "auth-provider:\n      name: gcp"}) {
            String config = "users:\n- name: ok\n  user:\n    token: t\n- name: u\n  user:\n    " + plugin + "\n";
            BusinessException e = assertThrows(BusinessException.class,
                    () -> runner.run(config, "eks", "kubectl get pods", 10000));
            assertTrue(e.getMessage().contains("集群「eks」"), e.getMessage());
            assertTrue(e.getMessage().contains("通过代理节点"), e.getMessage());
        }
        // JSON 写法同样识别
        assertThrows(BusinessException.class, () -> runner.run(
                "{\"users\":[{\"name\":\"u\",\"user\":{\"exec\":{\"command\":\"sh\"}}}]}", "eks", "kubectl get pods", 10000));
        assertEquals("", kubectl.read("calls"));
    }

    private String refused(String kubeconfig) throws Exception {
        BusinessException e = assertThrows(BusinessException.class,
                () -> runner.run(kubeconfig, "local-k8s", "kubectl get pods", 10000), kubeconfig);
        assertFalse(e.getMessage().contains("/data/secret"), "提示里不能带字段的值");
        assertEquals("", kubectl.read("calls"), "拒绝时不能执行 kubectl");
        return e.getMessage();
    }

    /** 直连的集群地址由配置的人决定，引用文件路径就能让 kubectl 把 OpsFlow 上的文件发出去 */
    @Test
    void fieldsReadingLocalFilesAreRefusedWithHowToFix() throws Exception {
        for (String field : new String[]{"tokenFile", "client-certificate", "client-key"}) {
            String message = refused("users:\n- name: u\n  user:\n    token: t\n    " + field + ": /data/secret\n");
            assertTrue(message.contains(field), message);
            // --flatten 只内嵌证书，不会把 tokenFile 换成 token，两种字段的改法不同
            assertTrue(message.contains(field.equals("tokenFile")
                    ? "请改用 token" : "kubectl config view --raw --flatten"), message);
            assertTrue(message.contains("通过代理节点"), message);
        }
        String message = refused("clusters:\n- name: c\n  cluster:\n    server: https://x\n    certificate-authority: /data/secret\n");
        assertTrue(message.contains("certificate-authority"), message);
        assertTrue(message.contains("--flatten"), message);
        // 检测里只看 kubectl 版本的那一步同样拒绝
        assertThrows(BusinessException.class, () -> runner.runWithoutProbe(
                "users:\n- name: u\n  user: {tokenFile: /data/secret}\n", "local-k8s", "kubectl version", 10000));
    }

    /** 阶段列表只显示失败原因的前 200 字，改法都要落在里面；集群名按 30 字、前缀按最长的步骤算 */
    @Test
    void refusalsFitInTheStageSummary() {
        String cluster = "长".repeat(30);
        String user = "users:\n- name: u\n  user:\n    ";
        Map<String, String> howToFix = new LinkedHashMap<>();
        howToFix.put(user + "exec: {command: sh}", "通过代理节点」");
        howToFix.put(user + "auth-provider: {name: gcp}", "通过代理节点」");
        howToFix.put(user + "tokenFile: /x", "通过代理节点」");
        howToFix.put(user + "client-certificate: /x", "通过代理节点」");
        howToFix.put(user + "client-key: /x", "通过代理节点」");
        howToFix.put("clusters:\n- name: c\n  cluster: {certificate-authority: /x}", "通过代理节点」");
        howToFix.put(user + "f".repeat(40) + ": x", "通过代理节点」");
        howToFix.put(user + "? [a]\n    : x", "通过代理节点」");
        howToFix.put("users: x", "结构不正确，不能在 OpsFlow 本机使用");
        howToFix.put("users: [", "不是有效的 YAML，不能在 OpsFlow 本机使用");
        howToFix.forEach((kubeconfig, ending) -> {
            String message = assertThrows(BusinessException.class,
                    () -> runner.run(kubeconfig, cluster, "kubectl get pods", 10000), kubeconfig).getMessage();
            String summary = StageErrorSummary.summarize("检查部署状态失败: " + message);
            assertTrue(message.contains(cluster), message);
            assertTrue(summary.endsWith(ending), message.length() + " 字，摘要: " + summary);
        });
    }

    @Test
    void unknownUserFieldIsRefused() throws Exception {
        assertTrue(refused("users:\n- name: u\n  user:\n    futureTokenPath: /data/secret\n").contains("futureTokenPath"));
    }

    /** kubectl 认得、而按字段名查找会漏掉的写法 */
    @Test
    void fieldsCannotBeHiddenFromTheCheck() throws Exception {
        String user = "\n- name: u\n  user: {tokenFile: /data/secret}\n";
        refused("!!binary dXNlcnM=:" + user);
        refused("users:\n- name: u\n  !!binary dXNlcg==: {tokenFile: /data/secret}\n");
        refused("users:\n- name: u\n  user: {!!binary dG9rZW5GaWxl: /data/secret}\n");
        refused("clusters:\n- name: c\n  cluster: {!!binary Y2VydGlmaWNhdGUtYXV0aG9yaXR5: /data/secret}\n");
        refused("\"<<\":\n  users:" + user.replace("\n", "\n  ") + "\n");
        refused("base: &b\n  tokenFile: /data/secret\nusers:\n- name: u\n  user:\n    <<: *b\n");
        refused("kind: Config\n---\nusers:" + user);
        refused("users:\n  u:\n    user: {tokenFile: /data/secret}\n");
    }

    @Test
    void embeddedCredentialsAndOtherSafeFieldsAreAccepted() throws Exception {
        String config = "apiVersion: v1\nkind: Config\npreferences: {}\ncurrent-context: x\nextensions: []\n"
                + "contexts:\n- name: x\n  context: {cluster: c, user: u, namespace: dev}\n"
                + "clusters:\n- name: c\n  cluster:\n    server: https://x\n    certificate-authority-data: Y2E=\n"
                + "    certificate-authority: \"\"\n    insecure-skip-tls-verify: false\n    tls-server-name: x\n"
                + "    proxy-url: http://p\n    disable-compression: true\n    extensions: []\n"
                + "users:\n- name: u\n  user:\n    token: t\n    tokenFile:\n    client-certificate-data: Yw==\n    client-key-data: aw==\n"
                + "    username: a\n    password: b\n    as: c\n    as-uid: d\n    as-groups: [e]\n    as-user-extra: {f: [g]}\n    extensions: []\n";

        assertTrue(runner.run(config, "local-k8s", "kubectl get pods", 10000).isSuccess());
        assertEquals(config, kubectl.read("kubeconfig"));
    }

    @Test
    void unparsableKubeconfigIsRefusedWithoutEchoingItsContent() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> runner.run("users: [\n  token: top-secret", "eks", "kubectl get pods", 10000));
        assertFalse(e.getMessage().contains("top-secret"), e.getMessage());
    }

    @Test
    void missingKubectlIsExplained() {
        ReflectionTestUtils.setField(runner, "platformEnv", Collections.singletonMap("PATH", "/nonexistent"));

        BusinessException e = assertThrows(BusinessException.class, () -> run("kubectl get pods"));

        assertTrue(e.getMessage().contains("没有 kubectl"), e.getMessage());
        assertTrue(e.getMessage().contains("通过代理节点"), e.getMessage());
    }

    @Test
    void unreachableClusterStopsBeforeTheScriptAndSuggestsProxyNode() throws Exception {
        kubectl.script("case \"$*\" in *--raw=/version*) echo 'Unable to connect to the server: dial tcp 10.0.0.1:6443: i/o timeout'; exit 1;; esac");

        NodeCommandHelper.CommandResult result = run("kubectl apply -f x");

        assertFalse(result.isSuccess());
        assertTrue(result.isClusterUnreachable());
        assertTrue(result.getErrorMessage().contains("连不上集群「local-k8s」"), result.getErrorMessage());
        assertTrue(result.getErrorMessage().contains("i/o timeout"), result.getErrorMessage());
        assertTrue(result.getErrorMessage().contains("通过代理节点"), result.getErrorMessage());
        assertFalse(kubectl.read("calls").contains("apply"), kubectl.read("calls"));
    }

    @Test
    void certificateErrorsAreNotReportedAsUnreachable() throws Exception {
        kubectl.script("echo 'Unable to connect to the server: tls: failed to verify certificate: x509: unknown authority'; exit 1");

        NodeCommandHelper.CommandResult result = run("kubectl get pods");

        assertFalse(result.isClusterUnreachable());
        assertEquals(1, result.getExitCode());
        assertTrue(result.getOutput().contains("x509"), result.getOutput());
    }

    @Test
    void clusterWithoutKubeconfigFailsInsteadOfFallingBack() throws Exception {
        when(credentials.requireClusterKubeconfig(7L, "local-k8s")).thenThrow(new BusinessException("没有可用的 Kubeconfig"));

        assertThrows(BusinessException.class,
                () -> runner.runOnCluster(7L, "local-k8s", "kubectl get pods", 10000, null, 1024, 1024));
        assertEquals("", kubectl.read("calls"));
    }
}
