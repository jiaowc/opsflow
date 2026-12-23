package com.opsflow.integration.pipeline;

import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.integration.ssh.SshClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 流水线模版没选节点时：默认不在平台本机执行，报错说明是哪个模版缺哪类节点、去哪里选；
 * 配置 opsflow.pipeline.allow-local-execution=true 时保持旧行为（在平台本机执行）。
 */
class NodeCommandHelperNoNodeTest {

    private SshClient sshClient;
    private NodeCommandHelper helper;

    @BeforeEach
    void setUp() {
        sshClient = mock(SshClient.class);
        helper = new NodeCommandHelper();
        ReflectionTestUtils.setField(helper, "buildNodeMapper", mock(BuildNodeMapper.class));
        ReflectionTestUtils.setField(helper, "sshClient", sshClient);
    }

    private static PipelineExecutionContext context(String pipelineName, Long buildNodeId, Long deployNodeId, Long stepNodeId) {
        PipelineExecutionContext context = new PipelineExecutionContext();
        PipelineExecutionContext.ExecutionOptions options = new PipelineExecutionContext.ExecutionOptions();
        options.setPipelineName(pipelineName);
        options.setBuildNodeId(buildNodeId);
        options.setDeployNodeId(deployNodeId);
        options.setNodeId(stepNodeId);
        context.setOptions(options);
        return context;
    }

    @Test
    void missingBuildNodeMessageNamesTemplateAndWhereToFix() {
        assertEquals("流水线模版「backend-pipeline」没有选择构建节点，不会在平台本机执行。"
                        + "请到「CI/CD 配置 → 流水线模版」编辑该模版，选择构建节点后重试",
                helper.missingNodeMessage(context("backend-pipeline", null, null, null), EnumSet.of(PipelineNodeKind.BUILD)));
    }

    @Test
    void missingDeployNodeMessageSaysDeployNode() {
        String message = helper.missingNodeMessage(context("deploy-pipeline", 3L, null, null),
                EnumSet.of(PipelineNodeKind.DEPLOY));
        assertTrue(message.startsWith("流水线模版「deploy-pipeline」没有选择部署节点"), message);
    }

    @Test
    void messageWithoutTemplateNameStillReadable() {
        String message = helper.missingNodeMessage(new PipelineExecutionContext(), EnumSet.of(PipelineNodeKind.BUILD));
        assertTrue(message.startsWith("流水线模版没有选择构建节点"), message);
    }

    @Test
    void noMessageWhenNodeSelectedOrStepSpecifiesNodeOrNoNodeNeeded() {
        assertNull(helper.missingNodeMessage(context("p", 3L, null, null), EnumSet.of(PipelineNodeKind.BUILD)));
        assertNull(helper.missingNodeMessage(context("p", null, 5L, null), EnumSet.of(PipelineNodeKind.DEPLOY)));
        // 步骤单独指定了节点：构建、部署都用它
        assertNull(helper.missingNodeMessage(context("p", null, null, 7L),
                EnumSet.of(PipelineNodeKind.BUILD, PipelineNodeKind.DEPLOY)));
        assertNull(helper.missingNodeMessage(context("p", null, null, null), EnumSet.noneOf(PipelineNodeKind.class)));
    }

    @Test
    void noMessageWhenLocalExecutionAllowed() {
        helper.setAllowLocalExecution(true);
        assertNull(helper.missingNodeMessage(context("p", null, null, null),
                EnumSet.of(PipelineNodeKind.BUILD, PipelineNodeKind.DEPLOY)));
    }

    @Test
    void buildCommandWithoutNodeFailsByDefaultAndDoesNotRunOnPlatform() {
        NodeCommandHelper.CommandResult result = helper.runOnBuildNode(
                context("backend-pipeline", null, null, null), "echo RAN_ON_PLATFORM");

        assertFalse(result.isSuccess());
        assertFalse(String.valueOf(result.getOutput()).contains("RAN_ON_PLATFORM"));
        assertTrue(String.valueOf(result.getErrorMessage()).contains("流水线模版「backend-pipeline」没有选择构建节点"),
                result.getErrorMessage());
        verifyNoInteractions(sshClient);
    }

    @Test
    void deployCommandWithoutNodeFailsByDefault() {
        NodeCommandHelper.CommandResult result = helper.runOnDeployNode(
                context("deploy-pipeline", 3L, null, null), "echo RAN_ON_PLATFORM");

        assertFalse(result.isSuccess());
        assertTrue(String.valueOf(result.getErrorMessage()).contains("没有选择部署节点"), result.getErrorMessage());
    }

    @Test
    void allowLocalExecutionKeepsOldBehaviour() {
        helper.setAllowLocalExecution(true);
        NodeCommandHelper.CommandResult result = helper.runOnBuildNode(
                context("backend-pipeline", null, null, null), "echo RAN_ON_PLATFORM");

        assertTrue(result.isSuccess(), result.getErrorMessage());
        assertTrue(result.getOutput().contains("RAN_ON_PLATFORM"));
    }

    @Test
    void nodeDescriptionExplainsMissingNode() {
        PipelineExecutionContext ctx = context("backend-pipeline", null, null, null);
        assertEquals("未选择（流水线模版没有选择构建节点）", helper.describeBuildNode(ctx));
        assertEquals("未选择（流水线模版没有选择部署节点）", helper.describeDeployNode(ctx));

        helper.setAllowLocalExecution(true);
        assertEquals("本机（流水线模版没有选择构建节点，按配置 opsflow.pipeline.allow-local-execution 在平台本机执行）",
                helper.describeBuildNode(ctx));
    }
}
