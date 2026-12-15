package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.step.StepExecutionResult;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CheckoutStepExecutorTest {

    @Test
    void noTempFileWithoutCredential() {
        assertEquals("", CheckoutStepExecutor.credentialSetup(null));
    }

    @Test
    void writesCredentialViaQuotedHeredoc() {
        String setup = CheckoutStepExecutor.credentialSetup("https://oauth2:a%40b@git.example.com");
        assertTrue(setup.startsWith("CRED=$(umask 077; mktemp); trap 'rm -f \"$CRED\"' EXIT; "));
        assertTrue(setup.contains("cat > \"$CRED\" <<'__OPSFLOW_GIT_CRED_EOF__'\nhttps://oauth2:a%40b@git.example.com\n__OPSFLOW_GIT_CRED_EOF__\n"));
    }

    /** 仓库地址前加 --，即使存进库里的是 -- 开头的值也不会被 git 当成参数（存疑第 8 条） */
    @Test
    void 仓库地址前加双横线() {
        CheckoutStepExecutor executor = MockInjector.inject(new CheckoutStepExecutor());
        NodeCommandHelper node = MockInjector.field(executor, "nodeCommandHelper");
        when(node.runOnBuildNode(any(PipelineExecutionContext.class), anyString()))
                .thenReturn(StepTestSupport.ok("__OPSFLOW_COMMIT_ID__=abc"));
        PipelineExecutionContext context = StepTestSupport.context();
        context.getService().setGitRepo("https://git.example.com/a/order.git");

        executor.execute("checkout", StepTestSupport.params(), context);

        ArgumentCaptor<String> command = ArgumentCaptor.forClass(String.class);
        verify(node).runOnBuildNode(any(PipelineExecutionContext.class), command.capture());
        String c = command.getValue();
        assertTrue(c.contains("clone --no-checkout -- 'https://git.example.com/a/order.git' "), c);
        assertTrue(c.contains("git remote set-url -- origin 'https://git.example.com/a/order.git'"), c);
    }

    /** 库里已存的 file:// 地址：拉代码直接失败，不发出命令 */
    @Test
    void 本地仓库地址不拉代码() {
        CheckoutStepExecutor executor = MockInjector.inject(new CheckoutStepExecutor());
        NodeCommandHelper node = MockInjector.field(executor, "nodeCommandHelper");
        PipelineExecutionContext context = StepTestSupport.context();
        context.getService().setGitRepo("file:///home/opsflow/workspace/other");

        StepExecutionResult result = executor.execute("checkout", StepTestSupport.params(), context);

        assertFalse(Boolean.TRUE.equals(result.getSuccess()));
        verify(node, never()).runOnBuildNode(any(PipelineExecutionContext.class), anyString());
    }

    /** 服务关联的 Git 组件已被删除：直接失败并说明原因，不再不带凭据去拉（私有库只会报看不懂的认证错误） */
    @Test
    void 关联的组件已删除时不拉代码() {
        CheckoutStepExecutor executor = MockInjector.inject(new CheckoutStepExecutor());
        NodeCommandHelper node = MockInjector.field(executor, "nodeCommandHelper");
        when(node.runOnBuildNode(any(PipelineExecutionContext.class), anyString()))
                .thenReturn(StepTestSupport.ok("__OPSFLOW_COMMIT_ID__=abc"));
        // 用真实的凭据服务，组件表查不到 ID 99
        com.opsflow.integration.git.GitCredentialService credentials =
                MockInjector.inject(new com.opsflow.integration.git.GitCredentialService());
        org.springframework.test.util.ReflectionTestUtils.setField(executor, "gitCredentialService", credentials);
        PipelineExecutionContext context = StepTestSupport.context();
        context.getService().setGitRepo("https://git.example.com/a/order.git");
        context.getService().setComponentId(99L);

        StepExecutionResult result = executor.execute("checkout", StepTestSupport.params(), context);

        assertFalse(Boolean.TRUE.equals(result.getSuccess()));
        assertTrue(String.valueOf(result.getErrorMessage()).contains("Git 组件（ID 99）已被删除"), result.getErrorMessage());
        verify(node, never()).runOnBuildNode(any(PipelineExecutionContext.class), anyString());
    }
}
