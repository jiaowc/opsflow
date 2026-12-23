package com.opsflow.integration.pipeline.step.impl;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 部署前检查拉镜像 Secret：从渲染后的清单里找名字、拼只读命令、按 kubectl 输出写提示 */
class ImagePullSecretPrecheckTest {

    private static final String DEPLOYMENT = "apiVersion: apps/v1\nkind: Deployment\nmetadata:\n  name: order\nspec:\n"
            + "  template:\n    spec:\n      imagePullSecrets:\n        - name: regcred\n        - name: harbor-registry-secret\n"
            + "      containers:\n        - name: order\n          image: h/p/order:1\n";
    private static final String SERVICE = "apiVersion: v1\nkind: Service\nmetadata:\n  name: order\nspec:\n  ports:\n    - port: 80\n";

    private static Set<String> names(String... values) {
        return new LinkedHashSet<>(Arrays.asList(values));
    }

    @Test
    void findsNamesActuallyWrittenInManifests() {
        // 写死的、变量渲染出来的都算；多文档、多文件、ServiceAccount 里的也算，按出现顺序去重
        String multi = SERVICE + "---\n" + DEPLOYMENT;
        String sa = "apiVersion: v1\nkind: ServiceAccount\nmetadata:\n  name: x\nimagePullSecrets:\n  - name: regcred\n  - name: sa-secret\n";
        assertEquals(names("regcred", "harbor-registry-secret", "sa-secret"),
                ImagePullSecretPrecheck.findNames(Arrays.asList(multi, sa)));
    }

    @Test
    void noImagePullSecretsMeansNothingToCheck() {
        assertTrue(ImagePullSecretPrecheck.findNames(Arrays.asList(SERVICE, "", null)).isEmpty());
    }

    @Test
    void brokenYamlIsReportedToCaller() {
        assertThrows(RuntimeException.class,
                () -> ImagePullSecretPrecheck.findNames(Collections.singletonList("a: [b\n")));
    }

    @Test
    void commandOnlyReadsNamesAndQuotes() {
        String cmd = ImagePullSecretPrecheck.buildCommand("prod", Arrays.asList("regcred", "a.b"));
        assertEquals("kubectl -n 'prod' get secret 'regcred' 'a.b' -o name --request-timeout=5s 2>&1", cmd);
        assertFalse(cmd.contains("-o yaml") || cmd.contains("-o json") || cmd.contains("describe"), "不能读 Secret 内容");
    }

    @Test
    void existingSecretsAreConfirmed() {
        String log = ImagePullSecretPrecheck.describe("prod", names("regcred"), "secret/regcred\n", null);
        assertEquals("拉镜像 Secret 检查：命名空间「prod」里已有 regcred\n", log);
    }

    @Test
    void missingSecretWarnsWithWhereToCreateIt() {
        String output = "secret/regcred\nError from server (NotFound): secrets \"harbor-registry-secret\" not found\n";
        String log = ImagePullSecretPrecheck.describe("prod", names("regcred", "harbor-registry-secret"), output, null);
        assertTrue(log.contains("已有 regcred"), log);
        assertTrue(log.contains("⚠ 警告：命名空间「prod」里没有拉镜像 Secret「harbor-registry-secret」"), log);
        assertTrue(log.contains("ImagePullBackOff"), log);
        assertTrue(log.contains("create secret docker-registry harbor-registry-secret"), log);
        assertTrue(log.contains("环境配置"), log);
        assertTrue(log.contains("本次照常部署"), log);
    }

    @Test
    void forbiddenMeansCannotCheck() {
        String output = "Error from server (Forbidden): secrets \"regcred\" is forbidden: User \"ci\" cannot get resource \"secrets\"\n";
        String log = ImagePullSecretPrecheck.describe("prod", names("regcred"), output, null);
        assertTrue(log.startsWith("无法检查拉镜像 Secret「regcred」是否存在（当前集群凭据没有读取 Secret 的权限）"), log);
        assertFalse(log.contains("⚠ 警告"), "查不了不能当成不存在");
    }

    @Test
    void executionFailureMeansCannotCheck() {
        String log = ImagePullSecretPrecheck.describe("prod", names("regcred"), null, "部署节点连接失败");
        assertTrue(log.contains("无法检查拉镜像 Secret「regcred」是否存在（部署节点连接失败）"), log);
        log = ImagePullSecretPrecheck.describe("prod", names("regcred"), "Unable to connect to the server: timeout\n", null);
        assertTrue(log.contains("（Unable to connect to the server: timeout）"), log);
    }

    @Test
    void invalidNameIsWarnedButNotQueried() {
        Set<String> found = names("${imagePullSecret}", "regcred");
        assertEquals(Collections.singletonList("regcred"), ImagePullSecretPrecheck.checkable(found));
        String log = ImagePullSecretPrecheck.describe("prod", found, "secret/regcred\n", null);
        assertTrue(log.contains("「${imagePullSecret}」不符合 K8s 资源名规则"), log);
    }

    @Test
    void similarNamesAreNotConfused() {
        // secret/regcred-old 不能当成 regcred 存在
        String log = ImagePullSecretPrecheck.describe("prod", names("regcred"),
                "secret/regcred-old\nError from server (NotFound): secrets \"regcred\" not found\n", null);
        assertTrue(log.contains("没有拉镜像 Secret「regcred」"), log);
    }
}
