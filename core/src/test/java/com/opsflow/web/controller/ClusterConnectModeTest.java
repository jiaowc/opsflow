package com.opsflow.web.controller;

import com.baomidou.mybatisplus.core.metadata.TableFieldInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.api.dto.ClusterDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.dao.mapper.ClusterMapper;
import com.opsflow.dao.model.BuildNode;
import com.opsflow.dao.model.Cluster;
import com.opsflow.support.MockInjector;
import com.opsflow.support.MybatisTableInfo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 集群接口的 connectMode / proxyNodeId：不带、null、各取值的行为 */
class ClusterConnectModeTest {

    private final ObjectMapper json = new ObjectMapper();
    private ClusterController controller;
    private ClusterMapper mapper;
    private Cluster stored;

    @BeforeEach
    void setUp() {
        controller = MockInjector.inject(new ClusterController());
        mapper = MockInjector.field(controller, "clusterMapper");
        BuildNodeMapper nodes = MockInjector.field(controller, "buildNodeMapper");
        when(nodes.selectById(9L)).thenReturn(node("proxy-node", "deploy"));
        when(nodes.selectById(2L)).thenReturn(node("build-node", "build"));
        stored = new Cluster();
        stored.setId(3L);
        stored.setName("k8s");
        stored.setConnectMode("proxy");
        stored.setProxyNodeId(9L);
        when(mapper.selectById(3L)).thenReturn(stored);
    }

    private static BuildNode node(String name, String type) {
        BuildNode node = new BuildNode();
        node.setName(name);
        node.setNodeType(type);
        return node;
    }

    private ClusterDTO body(String text) throws Exception {
        return json.readValue(text, ClusterDTO.class);
    }

    private Cluster created(String text) throws Exception {
        controller.createCluster(body(text));
        ArgumentCaptor<Cluster> captor = ArgumentCaptor.forClass(Cluster.class);
        verify(mapper).insert(captor.capture());
        return captor.getValue();
    }

    private String updateError(String text) {
        String message = assertThrows(BusinessException.class, () -> controller.updateCluster(3L, body(text))).getMessage();
        verify(mapper, never()).updateById(any(Cluster.class));
        return message;
    }

    @Test
    void createWithoutConnectModeIsDirect() throws Exception {
        Cluster cluster = created("{\"name\":\"a\",\"proxyNodeId\":9}");
        assertEquals("direct", cluster.getConnectMode());
        assertNull(cluster.getProxyNodeId());
    }

    @Test
    void createWithNullConnectModeIsDirect() throws Exception {
        assertEquals("direct", created("{\"name\":\"a\",\"connectMode\":null}").getConnectMode());
    }

    @Test
    void createWithProxyKeepsTheNode() throws Exception {
        Cluster cluster = created("{\"name\":\"a\",\"connectMode\":\"proxy\",\"proxyNodeId\":9}");
        assertEquals("proxy", cluster.getConnectMode());
        assertEquals(9L, cluster.getProxyNodeId());
    }

    @Test
    void updateWithoutConnectModeKeepsBothFields() throws Exception {
        ClusterDTO result = controller.updateCluster(3L, body("{\"description\":\"d\",\"proxyNodeId\":2}"));
        assertEquals("proxy", result.getConnectMode());
        assertEquals(9L, result.getProxyNodeId());
        assertEquals("proxy-node", result.getProxyNodeName());
    }

    @Test
    void updateWithNullConnectModeResetsAndClearsTheNode() throws Exception {
        controller.updateCluster(3L, body("{\"connectMode\":null,\"proxyNodeId\":9}"));
        assertNull(stored.getConnectMode());
        assertNull(stored.getProxyNodeId());
    }

    @Test
    void updateToDirectClearsTheNode() throws Exception {
        controller.updateCluster(3L, body("{\"connectMode\":\"direct\",\"proxyNodeId\":9}"));
        assertEquals("direct", stored.getConnectMode());
        assertNull(stored.getProxyNodeId());
    }

    @Test
    void invalidProxyNodeOrModeIsRejected() {
        assertTrue(updateError("{\"connectMode\":\"proxy\"}").contains("必须选择代理节点"));
        assertTrue(updateError("{\"connectMode\":\"proxy\",\"proxyNodeId\":404}").contains("不存在"));
        assertTrue(updateError("{\"connectMode\":\"proxy\",\"proxyNodeId\":2}").contains("部署节点"));
        assertTrue(updateError("{\"connectMode\":\"tunnel\"}").contains("连接方式只能是"));
    }

    @Test
    void nullIsReallyWrittenToTheDatabase() {
        MybatisTableInfo.init(Cluster.class);
        List<TableFieldInfo> fields = TableInfoHelper.getTableInfo(Cluster.class).getFieldList().stream()
                .filter(f -> f.getProperty().equals("connectMode") || f.getProperty().equals("proxyNodeId"))
                .collect(Collectors.toList());
        assertEquals(2, fields.size());
        fields.forEach(f -> assertFalse(f.getSqlSet(false, "et.").contains("<if "), f.getProperty()));
    }
}
