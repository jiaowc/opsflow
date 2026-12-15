package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.step.StepExecutionResult;
import com.opsflow.integration.registry.ImageRegistryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.opsflow.integration.pipeline.step.impl.StepTestSupport.WORKSPACE;
import static com.opsflow.integration.pipeline.step.impl.StepTestSupport.WORKSPACE_SHELL;
import static com.opsflow.integration.pipeline.step.impl.StepTestSupport.ok;
import static com.opsflow.integration.pipeline.step.impl.StepTestSupport.params;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 镜像制作：镜像路径里的命名空间可以和 K8s 命名空间不同名（环境的「镜像命名空间」、步骤参数 imageNamespace）。
 * 步骤输出的 namespace 是 K8s 命名空间，后面的回滚步骤据此 kubectl -n；镜像命名空间另外输出 imageNamespace。
 */
class DockerBuildStepExecutorImageNamespaceTest {

    private DockerBuildStepExecutor executor;
    private PipelineExecutionContext context;
    private List<String> commands;

    @BeforeEach
    void setUp() {
        NodeCommandHelper nodeCommandHelper = mock(NodeCommandHelper.class);
        executor = new DockerBuildStepExecutor();
        ReflectionTestUtils.setField(executor, "nodeCommandHelper", nodeCommandHelper);
        ReflectionTestUtils.setField(executor, "imageRegistryService", mock(ImageRegistryService.class));
        context = StepTestSupport.context();
        commands = new ArrayList<>();
        when(nodeCommandHelper.describeBuildNode(any())).thenReturn("build-1");
        when(nodeCommandHelper.runOnBuildNode(any(), anyString(), eq(WORKSPACE))).thenAnswer(invocation -> {
            commands.add(invocation.getArgument(1));
            return ok("");
        });
        when(nodeCommandHelper.captureOnBuildNode(any(), anyString(), eq(WORKSPACE))).thenReturn(ok(""));
    }

    @Test
    void environmentImageNamespaceIsUsedInTheImagePath() {
        context.getEnvironment().setImageNamespace("ruoyi");

        StepExecutionResult result = executor.execute("docker_build", params("tag", "v1"), context);

        assertTrue(result.getSuccess(), result.getErrorMessage());
        assertEquals("harbor.local/ruoyi/ruoyi-vue:v1", result.getOutputData().get("imageFullName"));
        assertTrue(commands.get(0).contains("-t 'harbor.local/ruoyi/ruoyi-vue:v1'"), commands.get(0));
    }

    @Test
    void outputsKeepNamespaceAsTheK8sNamespaceAndAddImageNamespace() {
        context.getEnvironment().setImageNamespace("ruoyi");

        Map<String, String> out = executor.execute("docker_build", params("tag", "v1"), context).getOutputData();

        assertEquals("ruoyi", out.get("imageNamespace"));
        assertEquals("dev", out.get("namespace"), "回滚步骤读 namespace 做 kubectl -n，不能变成镜像命名空间");
    }

    @Test
    void commandVariablesNamespaceIsTheImageNamespaceAndK8sNamespaceIsAvailable() {
        context.getEnvironment().setImageNamespace("ruoyi");

        executor.execute("docker_build", params("tag", "v1", "dockerBuildCommand",
                "echo ${k8sNamespace} && docker build -t ${harbor}/${namespace}/${serviceName}:${tag} -t x/${imageNamespace}/y ${workspace}"),
                context);

        assertEquals("echo dev && docker build -t 'harbor.local/ruoyi/ruoyi-vue:v1' -t x/ruoyi/y " + WORKSPACE_SHELL,
                commands.get(0));
    }

    @Test
    void stepParameterOverridesTheEnvironment() {
        context.getEnvironment().setImageNamespace("ruoyi");

        Map<String, String> out = executor.execute("docker_build",
                params("tag", "v1", "imageNamespace", " shared "), context).getOutputData();

        assertEquals("harbor.local/shared/ruoyi-vue:v1", out.get("imageFullName"));
        assertEquals("shared", out.get("imageNamespace"));
        assertEquals("dev", out.get("namespace"));
    }

    @Test
    void invalidStepParameterFailsWithoutBuilding() {
        StepExecutionResult result = executor.execute("docker_build",
                params("tag", "v1", "imageNamespace", "Team/App"), context);

        assertFalse(result.getSuccess());
        assertTrue(result.getErrorMessage().startsWith("镜像命名空间"), result.getErrorMessage());
        assertTrue(commands.isEmpty());
    }

    @Test
    void withoutImageNamespaceEverythingIsAsBefore() {
        Map<String, String> out = executor.execute("docker_build", params("tag", "v1"), context).getOutputData();
        assertEquals("harbor.local/dev/ruoyi-vue:v1", out.get("imageFullName"));
        assertEquals("dev", out.get("namespace"));
        assertEquals("dev", out.get("imageNamespace"));

        context.getEnvironment().setK8sNamespace(null);
        context.getEnvironment().setName("staging");
        out = executor.execute("docker_build", params("tag", "v1"), context).getOutputData();
        assertEquals("harbor.local/staging/ruoyi-vue:v1", out.get("imageFullName"));
        assertEquals("staging", out.get("namespace"), "没配 K8s 命名空间时 namespace 输出和以前一样是环境名");
    }
}
