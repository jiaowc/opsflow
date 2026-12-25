package com.opsflow.web.controller;

import com.opsflow.api.dto.BuildNodeDTO;
import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.dao.model.BuildNode;
import com.opsflow.support.MockInjector;
import com.opsflow.web.security.RequiresPermission;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** 节点列表：管理集群的人要能选代理节点；返回里不能有登录凭据 */
class NodeListAccessTest {

    private static boolean allows(String method, Class<?> argument, String permission) throws Exception {
        return Arrays.asList(NodeController.class.getMethod(method, argument)
                .getAnnotation(RequiresPermission.class).value()).contains(permission);
    }

    @Test
    void clusterManagerCanListNodesButNotManageThem() throws Exception {
        assertTrue(allows("listNodes", String.class, "cluster:manage"));
        assertFalse(allows("deleteNode", Long.class, "cluster:manage"));
    }

    @Test
    void listDoesNotReturnLoginSecrets() {
        NodeController controller = MockInjector.inject(new NodeController());
        BuildNode node = new BuildNode();
        node.setPassword("p");
        node.setPrivateKey("k");
        node.setPrivateKeyPassphrase("s");
        when(MockInjector.<BuildNodeMapper>field(controller, "buildNodeMapper").selectList(any()))
                .thenReturn(Collections.singletonList(node));

        BuildNodeDTO dto = controller.listNodes("deploy").get(0);

        assertNull(dto.getPassword());
        assertNull(dto.getPrivateKey());
        assertNull(dto.getPrivateKeyPassphrase());
    }
}
