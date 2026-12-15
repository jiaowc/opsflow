package com.opsflow.service.impl.pipeline;

import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.dao.model.BuildNode;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.integration.ssh.SshClient;
import com.opsflow.integration.ssh.SshCommandResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;

/**
 * 多个构建节点里有的已删除时，要选还存在的节点，不能选中已删除的那个（它会让命令改在本机执行）。
 */
@ExtendWith(MockitoExtension.class)
class BuildNodeSelectorTest {

    @Mock
    private BuildNodeMapper buildNodeMapper;

    @Mock
    private SshClient sshClient;

    @InjectMocks
    private BuildNodeSelector selector;

    @Test
    void skipsDeletedNodeEvenWhenTheRemainingOneIsUnreachable() {
        lenient().when(buildNodeMapper.selectById(1L)).thenReturn(null);
        lenient().when(buildNodeMapper.selectById(2L)).thenReturn(node(2L));
        lenient().when(sshClient.executeCheck(any(), anyString())).thenReturn(SshCommandResult.fail("timeout"));

        assertEquals(Long.valueOf(2L), selector.selectBuildNodeId(pipeline("1,2")));
    }

    @Test
    void prefersTheLessLoadedExistingNode() {
        lenient().when(buildNodeMapper.selectById(1L)).thenReturn(node(1L));
        lenient().when(buildNodeMapper.selectById(2L)).thenReturn(node(2L));
        lenient().when(sshClient.executeCheck(org.mockito.ArgumentMatchers.argThat(n -> n != null && n.getId() == 1L), anyString()))
                .thenReturn(SshCommandResult.ok("4 3.0"));
        lenient().when(sshClient.executeCheck(org.mockito.ArgumentMatchers.argThat(n -> n != null && n.getId() == 2L), anyString()))
                .thenReturn(SshCommandResult.ok("4 1.0"));

        assertEquals(Long.valueOf(2L), selector.selectBuildNodeId(pipeline("1,2")));
    }

    @Test
    void allCandidatesDeletedReturnsTheFirstSoTheStepFailsWithAClearReason() {
        lenient().when(buildNodeMapper.selectById(any())).thenReturn(null);

        assertEquals(Long.valueOf(1L), selector.selectBuildNodeId(pipeline("1,2")));
    }

    private static Pipeline pipeline(String buildNodeIds) {
        Pipeline p = new Pipeline();
        p.setBuildNodeIds(buildNodeIds);
        return p;
    }

    private static BuildNode node(Long id) {
        BuildNode n = new BuildNode();
        n.setId(id);
        n.setName("node-" + id);
        return n;
    }
}
