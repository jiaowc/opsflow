package com.opsflow.web.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.api.dto.EnvDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.ClusterMapper;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.model.Env;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** 环境的「默认副本数」：可空（视为 1），0 ~ 100；修改时不带表示不改，传 null 表示清空 */
@ExtendWith(MockitoExtension.class)
class EnvControllerDefaultReplicasTest {

    @Mock
    private EnvMapper envMapper;

    @Mock
    private ClusterMapper clusterMapper;

    @InjectMocks
    private EnvController controller;

    private Env stored;

    @BeforeEach
    void setUp() {
        lenient().when(envMapper.selectList(any())).thenReturn(Collections.emptyList());
        stored = new Env();
        stored.setId(3L);
        stored.setName("test");
        stored.setEnvType(Env.TYPE_NON_PROD);
        stored.setK8sNamespace("ruoyi-test");
        stored.setDefaultReplicas(3);
        stored.setStatus(1);
        lenient().when(envMapper.selectById(3L)).thenReturn(stored);
    }

    private static EnvDTO request() {
        EnvDTO dto = new EnvDTO();
        dto.setName("test");
        dto.setEnvType(Env.TYPE_NON_PROD);
        dto.setK8sNamespace("ruoyi-test");
        dto.setStatus(1);
        return dto;
    }

    @Test
    void createSavesDefaultReplicas() {
        EnvDTO req = request();
        req.setDefaultReplicas(2);
        ArgumentCaptor<Env> captor = ArgumentCaptor.forClass(Env.class);
        EnvDTO dto = controller.createEnv(req);
        verify(envMapper).insert(captor.capture());
        assertEquals(2, captor.getValue().getDefaultReplicas());
        assertEquals(2, dto.getDefaultReplicas());
    }

    @Test
    void createWithoutDefaultReplicasLeavesItEmpty() {
        ArgumentCaptor<Env> captor = ArgumentCaptor.forClass(Env.class);
        controller.createEnv(request());
        verify(envMapper).insert(captor.capture());
        assertNull(captor.getValue().getDefaultReplicas());
    }

    @Test
    void zeroAndHundredAreAllowed() {
        EnvDTO req = request();
        req.setDefaultReplicas(0);
        controller.updateEnv(3L, req);
        assertEquals(0, stored.getDefaultReplicas());
        req.setDefaultReplicas(100);
        controller.updateEnv(3L, req);
        assertEquals(100, stored.getDefaultReplicas());
    }

    @Test
    void outOfRangeIsRejected() {
        EnvDTO req = request();
        req.setDefaultReplicas(101);
        BusinessException e = assertThrows(BusinessException.class, () -> controller.createEnv(req));
        assertTrue(e.getMessage().contains("默认副本数"), e.getMessage());
        req.setDefaultReplicas(-1);
        assertThrows(BusinessException.class, () -> controller.updateEnv(3L, req));
        assertEquals(3, stored.getDefaultReplicas());
        verify(envMapper, never()).insert(any(Env.class));
    }

    @Test
    void updateWithoutTheFieldKeepsIt() throws Exception {
        // 旧前端 / 脚本不带这个字段：按 JSON 反序列化，不能当成清空
        EnvDTO req = new ObjectMapper().readValue(
                "{\"name\":\"test\",\"envType\":\"nonprod\",\"k8sNamespace\":\"ruoyi-test\",\"status\":1}", EnvDTO.class);
        assertFalse(req.defaultReplicasProvided());
        controller.updateEnv(3L, req);
        assertEquals(3, stored.getDefaultReplicas());
    }

    @Test
    void updateWithNullClearsIt() throws Exception {
        EnvDTO req = new ObjectMapper().readValue(
                "{\"name\":\"test\",\"envType\":\"nonprod\",\"k8sNamespace\":\"ruoyi-test\",\"status\":1,"
                        + "\"defaultReplicas\":null}", EnvDTO.class);
        assertTrue(req.defaultReplicasProvided());
        EnvDTO dto = controller.updateEnv(3L, req);
        assertNull(stored.getDefaultReplicas());
        assertNull(dto.getDefaultReplicas());
    }

    @Test
    void providedFlagIsNotSerialized() throws Exception {
        EnvDTO dto = request();
        dto.setDefaultReplicas(2);
        String json = new ObjectMapper().writeValueAsString(dto);
        assertTrue(json.contains("\"defaultReplicas\":2"), json);
        assertFalse(json.contains("Provided"), json);
    }
}
