package com.opsflow.web.controller;

import com.opsflow.api.dto.EnvDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.ClusterMapper;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.model.Cluster;
import com.opsflow.dao.model.Env;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 同一个集群的同一个命名空间，只要涉及的两个环境里有一个是生产环境，就不能共用：
 * 否则只有非生产权限的人也能把服务部署、回滚到生产命名空间。两个非生产环境共用仍然允许。
 */
@ExtendWith(MockitoExtension.class)
class EnvControllerNamespaceConflictTest {

    @Mock
    private EnvMapper envMapper;

    @Mock
    private ClusterMapper clusterMapper;

    @InjectMocks
    private EnvController controller;

    @BeforeEach
    void setUp() {
        Cluster kind = new Cluster();
        kind.setId(1L);
        kind.setName("local-kind");
        lenient().when(clusterMapper.selectById(1L)).thenReturn(kind);
        Cluster other = new Cluster();
        other.setId(9L);
        other.setName("other");
        lenient().when(clusterMapper.selectById(9L)).thenReturn(other);
        // 库里已有：生产环境 prod（集群 1 / 命名空间 prod）、非生产环境 dev 和 test（集群 1 / 命名空间 shared）
        lenient().when(envMapper.selectList(any())).thenReturn(Arrays.asList(
                env(2L, "prod", Env.TYPE_PROD, 1L, "prod"),
                env(3L, "dev", Env.TYPE_NON_PROD, 1L, "shared"),
                env(4L, "test", Env.TYPE_NON_PROD, 1L, "shared")));
    }

    private static Env env(Long id, String name, String type, Long clusterId, String namespace) {
        Env e = new Env();
        e.setId(id);
        e.setName(name);
        e.setEnvType(type);
        e.setClusterId(clusterId);
        e.setK8sNamespace(namespace);
        e.setStatus(1);
        return e;
    }

    private static EnvDTO request(String name, String type, Long clusterId, String namespace) {
        EnvDTO dto = new EnvDTO();
        dto.setName(name);
        dto.setEnvType(type);
        dto.setClusterId(clusterId);
        dto.setK8sNamespace(namespace);
        dto.setStatus(1);
        return dto;
    }

    @Test
    void createNonProdOnProdNamespaceIsRejected() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> controller.createEnv(request("demo", Env.TYPE_NON_PROD, 1L, "prod")));
        assertTrue(e.getMessage().contains("local-kind"), e.getMessage());
        assertTrue(e.getMessage().contains("生产环境「prod」"), e.getMessage());
        verify(envMapper, never()).insert(any(Env.class));
    }

    @Test
    void createProdOnNonProdNamespaceIsRejected() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> controller.createEnv(request("prod2", Env.TYPE_PROD, 1L, "shared")));
        assertTrue(e.getMessage().contains("非生产环境「dev」"), e.getMessage());
        verify(envMapper, never()).insert(any(Env.class));
    }

    @Test
    void updateNonProdOntoProdNamespaceIsRejected() {
        lenient().when(envMapper.selectById(3L)).thenReturn(env(3L, "dev", Env.TYPE_NON_PROD, 1L, "shared"));
        BusinessException e = assertThrows(BusinessException.class,
                () -> controller.updateEnv(3L, request("dev", Env.TYPE_NON_PROD, 1L, "prod")));
        assertTrue(e.getMessage().contains("生产环境「prod」"), e.getMessage());
        verify(envMapper, never()).updateById(any(Env.class));
    }

    @Test
    void changingSharedNonProdToProdIsRejected() {
        lenient().when(envMapper.selectById(3L)).thenReturn(env(3L, "dev", Env.TYPE_NON_PROD, 1L, "shared"));
        assertThrows(BusinessException.class,
                () -> controller.updateEnv(3L, request("dev", Env.TYPE_PROD, 1L, "shared")));
        verify(envMapper, never()).updateById(any(Env.class));
    }

    @Test
    void twoNonProdEnvsMayShareNamespace() {
        controller.createEnv(request("qa", Env.TYPE_NON_PROD, 1L, "shared"));
        verify(envMapper).insert(any(Env.class));
    }

    @Test
    void editingProdItselfIsNotAConflict() {
        lenient().when(envMapper.selectById(2L)).thenReturn(env(2L, "prod", Env.TYPE_PROD, 1L, "prod"));
        controller.updateEnv(2L, request("prod", Env.TYPE_PROD, 1L, "prod"));
        verify(envMapper).updateById(any(Env.class));
    }

    @Test
    void sameNamespaceOnAnotherClusterIsAllowed() {
        controller.createEnv(request("demo", Env.TYPE_NON_PROD, 9L, "prod"));
        verify(envMapper).insert(any(Env.class));
    }

    @Test
    void emptyNamespaceIsNotChecked() {
        controller.createEnv(request("demo", Env.TYPE_NON_PROD, 1L, ""));
        verify(envMapper).insert(any(Env.class));
    }
}
