package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.integration.k8s.K8sCredentialService;
import com.opsflow.integration.pipeline.DeployTarget;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.step.StepExecutionResult;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static com.opsflow.integration.pipeline.step.impl.StepTestSupport.context;
import static com.opsflow.integration.pipeline.step.impl.StepTestSupport.failed;
import static com.opsflow.integration.pipeline.step.impl.StepTestSupport.ok;
import static com.opsflow.integration.pipeline.step.impl.StepTestSupport.params;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 部署步骤在 apply 之前检查清单里的 imagePullSecrets：不存在写警告、查不了写提示，都照常部署；
 * 清单里没有 imagePullSecrets 就不查。
 */
class DeployStepExecutorImagePullSecretTest {

    @TempDir
    Path dir;

    private DeployStepExecutor executor;
    private NodeCommandHelper nodeCommandHelper;

    @BeforeEach
    void setUp() {
        executor = MockInjector.inject(new DeployStepExecutor());
        nodeCommandHelper = MockInjector.field(executor, "nodeCommandHelper");
        K8sCredentialService credentials = MockInjector.field(executor, "k8sCredentialService");
        when(credentials.buildRemoteKubeconfigSetup(any(), any(), any())).thenReturn("");
        when(nodeCommandHelper.resolveDeployTarget(any())).thenReturn(DeployTarget.of(null, 5L));
        when(nodeCommandHelper.describeDeployNode(any())).thenReturn("deploy-1");
        when(nodeCommandHelper.runOnDeployNode(any(), anyString())).thenReturn(ok(""));
    }

    private String manifest(String yaml) throws Exception {
        Path file = dir.resolve("deployment.yaml");
        Files.write(file, yaml.getBytes(StandardCharsets.UTF_8));
        return file.toString();
    }

    private StepExecutionResult deploy(String yaml) throws Exception {
        PipelineExecutionContext context = context();
        return executor.execute("deploy",
                params("imageFullName", "harbor.local/dev/ruoyi-vue:1", "renderedManifests", manifest(yaml)), context);
    }

    private static final String WITH_SECRET = "apiVersion: apps/v1\nkind: Deployment\nmetadata:\n  name: ruoyi-vue\nspec:\n"
            + "  template:\n    spec:\n      imagePullSecrets:\n        - name: regcred\n";

    @Test
    void missingSecretWarnsAndStillDeploys() throws Exception {
        when(nodeCommandHelper.captureOnDeployNode(any(), anyString()))
                .thenReturn(failed(1, "Error from server (NotFound): secrets \"regcred\" not found\n", "exit 1"));

        StepExecutionResult result = deploy(WITH_SECRET);

        assertTrue(result.getSuccess(), result.getErrorMessage());
        assertTrue(result.getLog().contains("⚠ 警告：命名空间「dev」里没有拉镜像 Secret「regcred」"), result.getLog());
        // 先检查、再 apply；检查只用 get ... -o name，不读内容
        InOrder order = inOrder(nodeCommandHelper);
        ArgumentCaptor<String> check = ArgumentCaptor.forClass(String.class);
        order.verify(nodeCommandHelper).captureOnDeployNode(any(), check.capture());
        order.verify(nodeCommandHelper).runOnDeployNode(any(), argThat(cmd -> cmd.contains(" apply -f -")));
        assertTrue(check.getValue().contains("kubectl -n 'dev' get secret 'regcred' -o name"), check.getValue());
        assertFalse(check.getValue().contains("-o yaml"));
    }

    @Test
    void existingSecretIsConfirmed() throws Exception {
        when(nodeCommandHelper.captureOnDeployNode(any(), anyString())).thenReturn(ok("secret/regcred\n"));

        StepExecutionResult result = deploy(WITH_SECRET);

        assertTrue(result.getSuccess());
        assertTrue(result.getLog().contains("拉镜像 Secret 检查：命名空间「dev」里已有 regcred"), result.getLog());
    }

    @Test
    void checkFailureOnlyHintsAndStillDeploys() throws Exception {
        when(nodeCommandHelper.captureOnDeployNode(any(), anyString())).thenThrow(new IllegalStateException("SSH 断开"));

        StepExecutionResult result = deploy(WITH_SECRET);

        assertTrue(result.getSuccess(), result.getErrorMessage());
        assertTrue(result.getLog().contains("无法检查拉镜像 Secret「regcred」是否存在（SSH 断开）"), result.getLog());
    }

    @Test
    void noImagePullSecretsSkipsTheCheck() throws Exception {
        StepExecutionResult result = deploy("apiVersion: v1\nkind: Service\nmetadata:\n  name: ruoyi-vue\n");

        assertTrue(result.getSuccess());
        verify(nodeCommandHelper, never()).captureOnDeployNode(any(), anyString());
        assertFalse(result.getLog().contains("拉镜像 Secret"), result.getLog());
    }
}
