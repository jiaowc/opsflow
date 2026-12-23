package com.opsflow.integration.pipeline;

import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.integration.ssh.SshClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 流水线配置的节点被删除后，命令不能改在平台本机执行。
 */
class NodeCommandHelperDeletedNodeTest {

    private BuildNodeMapper buildNodeMapper;
    private SshClient sshClient;
    private NodeCommandHelper helper;

    @BeforeEach
    void setUp() {
        buildNodeMapper = mock(BuildNodeMapper.class);
        sshClient = mock(SshClient.class);
        helper = new NodeCommandHelper();
        ReflectionTestUtils.setField(helper, "buildNodeMapper", buildNodeMapper);
        ReflectionTestUtils.setField(helper, "sshClient", sshClient);
    }

    @Test
    void deletedBuildNodeFailsInsteadOfRunningLocally() {
        PipelineExecutionContext context = new PipelineExecutionContext();
        PipelineExecutionContext.ExecutionOptions options = new PipelineExecutionContext.ExecutionOptions();
        options.setBuildNodeId(99L);
        context.setOptions(options);

        NodeCommandHelper.CommandResult result = helper.runOnBuildNode(context, "echo RAN_ON_PLATFORM");

        assertFalse(result.isSuccess(), "已删除的节点不能回退到本机执行");
        assertFalse(String.valueOf(result.getOutput()).contains("RAN_ON_PLATFORM"));
        assertTrue(String.valueOf(result.getErrorMessage()).contains("ID 99"), result.getErrorMessage());
        assertTrue(String.valueOf(result.getErrorMessage()).contains("已被删除"), result.getErrorMessage());
        verifyNoInteractions(sshClient);
    }

    @Test
    void deletedDeployNodeFailsInsteadOfRunningLocally() {
        PipelineExecutionContext context = new PipelineExecutionContext();
        PipelineExecutionContext.ExecutionOptions options = new PipelineExecutionContext.ExecutionOptions();
        options.setDeployNodeId(98L);
        context.setOptions(options);

        NodeCommandHelper.CommandResult result = helper.runOnDeployNode(context, "echo RAN_ON_PLATFORM");

        assertFalse(result.isSuccess());
        assertTrue(String.valueOf(result.getErrorMessage()).contains("ID 98"), result.getErrorMessage());
    }

    @Test
    void runOnNodeWithDeletedNodeFailsInsteadOfRunningLocally() {
        NodeCommandHelper.CommandResult result = helper.runOnNode(97L, "echo RAN_ON_PLATFORM");

        assertFalse(result.isSuccess());
        assertFalse(String.valueOf(result.getOutput()).contains("RAN_ON_PLATFORM"));
        assertTrue(String.valueOf(result.getErrorMessage()).contains("ID 97"), result.getErrorMessage());
    }

    @Test
    void noNodeConfiguredStillRunsLocally() {
        NodeCommandHelper.CommandResult result = helper.runOnNode(null, "echo LOCAL_OK");

        assertTrue(result.isSuccess(), result.getErrorMessage());
        assertTrue(result.getOutput().contains("LOCAL_OK"));
    }
}
