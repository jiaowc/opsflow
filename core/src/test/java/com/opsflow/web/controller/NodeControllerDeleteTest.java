package com.opsflow.web.controller;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.dao.mapper.ClusterMapper;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.mapper.PipelineStepDefMapper;
import com.opsflow.dao.model.BuildNode;
import com.opsflow.dao.model.Cluster;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.service.reference.ClusterProxyNodeReferenceChecker;
import com.opsflow.service.reference.PipelineConfigReferenceChecker;
import com.opsflow.service.reference.ResourceDeletionGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 删除节点前要检查流水线模版的构建节点、部署节点和步骤指定节点，以及集群的代理节点。
 */
@ExtendWith(MockitoExtension.class)
class NodeControllerDeleteTest {

    @Mock
    private BuildNodeMapper buildNodeMapper;

    @Mock
    private PipelineMapper pipelineMapper;

    @Mock
    private PipelineStepDefMapper pipelineStepDefMapper;

    @Mock
    private ClusterMapper clusterMapper;

    @InjectMocks
    private NodeController controller;

    @BeforeEach
    void wireDeletionGuard() {
        ReflectionTestUtils.setField(controller, "deletionGuard", new ResourceDeletionGuard(
                Arrays.asList(new PipelineConfigReferenceChecker(pipelineMapper, pipelineStepDefMapper),
                        new ClusterProxyNodeReferenceChecker(clusterMapper))));
    }

    @Test
    void deleteIsRejectedWhilePipelinesUseTheNode() {
        lenient().when(buildNodeMapper.selectById(7L)).thenReturn(new BuildNode());
        lenient().when(buildNodeMapper.deleteById(7L)).thenReturn(1);
        lenient().when(pipelineMapper.selectList(any())).thenReturn(Arrays.asList(
                pipeline(1L, "ci-build", "17, 7", null, null),
                pipeline(2L, "cd-deploy", null, 7L, null),
                pipeline(3L, "step-node", null, null,
                        "[{\"stepTemplateId\":5,\"order\":1,\"nodeSelection\":\"specific\",\"nodeId\":7}]"),
                pipeline(4L, "other", "17,70", 8L,
                        "[{\"stepTemplateId\":5,\"order\":1,\"nodeSelection\":\"auto\",\"nodeId\":7}]")));

        BusinessException e = assertThrows(BusinessException.class, () -> controller.deleteNode(7L));

        assertTrue(e.getMessage().contains("ci-build"), e.getMessage());
        assertTrue(e.getMessage().contains("cd-deploy"), e.getMessage());
        assertTrue(e.getMessage().contains("step-node"), e.getMessage());
        assertFalse(e.getMessage().contains("other"), e.getMessage());
        // 节点没有禁用功能，提示里不能叫人去禁用
        assertFalse(e.getMessage().contains("禁用"), e.getMessage());
        verify(buildNodeMapper, never()).deleteById(7L);
    }

    @Test
    void deleteIsRejectedWhileClustersUseTheNodeAsProxy() {
        lenient().when(buildNodeMapper.selectById(7L)).thenReturn(new BuildNode());
        lenient().when(buildNodeMapper.deleteById(7L)).thenReturn(1);
        Cluster cluster = new Cluster();
        cluster.setName("remote-k8s");
        lenient().when(clusterMapper.selectList(any())).thenReturn(Arrays.asList(cluster));

        BusinessException e = assertThrows(BusinessException.class, () -> controller.deleteNode(7L));

        assertTrue(e.getMessage().contains("remote-k8s"), e.getMessage());
        assertTrue(e.getMessage().contains("代理节点"), e.getMessage());
        verify(buildNodeMapper, never()).deleteById(7L);
    }

    @Test
    void unusedNodeCanBeDeleted() {
        lenient().when(buildNodeMapper.selectById(7L)).thenReturn(new BuildNode());
        lenient().when(buildNodeMapper.deleteById(7L)).thenReturn(1);
        lenient().when(pipelineMapper.selectList(any())).thenReturn(Arrays.asList(
                pipeline(4L, "other", "17,70", 8L, null)));

        assertTrue(controller.deleteNode(7L));
    }

    private static Pipeline pipeline(Long id, String name, String buildNodeIds, Long deployNodeId, String stepsConfig) {
        Pipeline p = new Pipeline();
        p.setId(id);
        p.setName(name);
        p.setBuildNodeIds(buildNodeIds);
        p.setDeployNodeId(deployNodeId);
        p.setStepsConfig(stepsConfig);
        return p;
    }
}
