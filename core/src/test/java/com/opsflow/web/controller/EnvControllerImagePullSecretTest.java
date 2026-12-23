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

import java.util.Arrays;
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
import static org.mockito.Mockito.when;

/**
 * 环境的「拉镜像 Secret 名」：可空（用 harbor-registry-secret），按 K8s 资源名规则校验；
 * 修改时不带表示不改，传 null 或空串表示清空。
 */
@ExtendWith(MockitoExtension.class)
class EnvControllerImagePullSecretTest {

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
        stored.setImagePullSecret("regcred");
        stored.setStatus(1);
        lenient().when(envMapper.selectById(3L)).thenReturn(stored);
    }

    private static EnvDTO request(String secret) {
        EnvDTO dto = new EnvDTO();
        dto.setName("test");
        dto.setEnvType(Env.TYPE_NON_PROD);
        dto.setK8sNamespace("ruoyi-test");
        dto.setStatus(1);
        dto.setImagePullSecret(secret);
        return dto;
    }

    private static EnvDTO parse(String extra) throws Exception {
        return new ObjectMapper().readValue("{\"name\":\"test\",\"envType\":\"nonprod\",\"k8sNamespace\":\"ruoyi-test\","
                + "\"status\":1" + extra + "}", EnvDTO.class);
    }

    @Test
    void createSavesTrimmedNameAndReturnsEffective() {
        ArgumentCaptor<Env> captor = ArgumentCaptor.forClass(Env.class);
        EnvDTO dto = controller.createEnv(request(" my-registry.secret "));
        verify(envMapper).insert(captor.capture());
        assertEquals("my-registry.secret", captor.getValue().getImagePullSecret());
        assertEquals("my-registry.secret", dto.getEffectiveImagePullSecret());
    }

    @Test
    void blankMeansDefaultSecret() {
        ArgumentCaptor<Env> captor = ArgumentCaptor.forClass(Env.class);
        EnvDTO dto = controller.createEnv(request("  "));
        verify(envMapper).insert(captor.capture());
        assertNull(captor.getValue().getImagePullSecret());
        assertEquals("harbor-registry-secret", dto.getEffectiveImagePullSecret());
    }

    @Test
    void invalidNamesAreRejected() {
        String tooLong = String.join("", Collections.nCopies(254, "a"));
        for (String bad : Arrays.asList("Regcred", "reg_cred", "-regcred", "regcred-", "reg cred", "a..b", "reg/cred", tooLong)) {
            BusinessException e = assertThrows(BusinessException.class, () -> controller.createEnv(request(bad)), bad);
            assertTrue(e.getMessage().startsWith("拉镜像 Secret 名格式不对"), e.getMessage());
        }
        verify(envMapper, never()).insert(any(Env.class));
        controller.createEnv(request(String.join("", Collections.nCopies(253, "a"))));
    }

    @Test
    void updateWithoutTheFieldKeepsIt() throws Exception {
        EnvDTO req = parse("");
        assertFalse(req.imagePullSecretProvided());
        controller.updateEnv(3L, req);
        assertEquals("regcred", stored.getImagePullSecret());
    }

    @Test
    void updateWithNullOrEmptyClearsIt() throws Exception {
        EnvDTO dto = controller.updateEnv(3L, parse(",\"imagePullSecret\":null"));
        assertNull(stored.getImagePullSecret());
        assertEquals("harbor-registry-secret", dto.getEffectiveImagePullSecret());
        stored.setImagePullSecret("regcred");
        controller.updateEnv(3L, parse(",\"imagePullSecret\":\"\""));
        assertNull(stored.getImagePullSecret());
    }

    @Test
    void updateInvalidKeepsStoredValue() {
        assertThrows(BusinessException.class, () -> controller.updateEnv(3L, request("Bad_Name")));
        assertEquals("regcred", stored.getImagePullSecret());
    }

    @Test
    void listCarriesEffectiveValue() {
        Env plain = new Env();
        plain.setId(4L);
        plain.setName("dev");
        when(envMapper.selectList(any())).thenReturn(Arrays.asList(stored, plain));
        assertEquals("regcred", controller.listEnvs().get(0).getEffectiveImagePullSecret());
        assertEquals("harbor-registry-secret", controller.listEnvs().get(1).getEffectiveImagePullSecret());
    }

    @Test
    void providedFlagIsNotSerialized() throws Exception {
        String json = new ObjectMapper().writeValueAsString(request("regcred"));
        assertTrue(json.contains("\"imagePullSecret\":\"regcred\""), json);
        assertFalse(json.contains("Provided"), json);
    }
}
