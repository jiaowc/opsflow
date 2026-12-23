package com.opsflow.web.controller;

import com.opsflow.api.dto.EnvDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.ClusterMapper;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.model.Env;
import com.opsflow.integration.registry.ImageRegistryService;
import com.opsflow.integration.registry.RegistryException;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 环境的「镜像命名空间」：Harbor 项目可以和 K8s 命名空间不同名；留空与以前一样用 K8s 命名空间。
 * 镜像仓库里没有这个项目时只提示、不拦截。
 */
@ExtendWith(MockitoExtension.class)
class EnvControllerImageNamespaceTest {

    @Mock
    private EnvMapper envMapper;

    @Mock
    private ClusterMapper clusterMapper;

    @Mock
    private ImageRegistryService imageRegistryService;

    @InjectMocks
    private EnvController controller;

    private Env stored;

    @BeforeEach
    void setUp() {
        lenient().when(envMapper.selectList(any())).thenReturn(Collections.emptyList());
        lenient().when(imageRegistryService.supportsBrowse()).thenReturn(true);
        lenient().when(imageRegistryService.listNamespaces()).thenReturn(Arrays.asList("ruoyi", "ruoyi-test"));
        stored = new Env();
        stored.setId(3L);
        stored.setName("test");
        stored.setEnvType(Env.TYPE_NON_PROD);
        stored.setK8sNamespace("ruoyi-test");
        stored.setImageNamespace("ruoyi");
        stored.setStatus(1);
        lenient().when(envMapper.selectById(3L)).thenReturn(stored);
    }

    private static EnvDTO request(String imageNamespace) {
        EnvDTO dto = new EnvDTO();
        dto.setName("test");
        dto.setEnvType(Env.TYPE_NON_PROD);
        dto.setK8sNamespace("ruoyi-test");
        dto.setImageNamespace(imageNamespace);
        dto.setStatus(1);
        return dto;
    }

    @Test
    void createSavesTrimmedImageNamespaceAndReturnsTheEffectiveOne() {
        ArgumentCaptor<Env> captor = ArgumentCaptor.forClass(Env.class);
        EnvDTO dto = controller.createEnv(request(" ruoyi "));
        verify(envMapper).insert(captor.capture());
        assertEquals("ruoyi", captor.getValue().getImageNamespace());
        assertEquals("ruoyi", dto.getImageNamespace());
        assertEquals("ruoyi", dto.getEffectiveImageNamespace());
        assertNull(dto.getImageNamespaceWarning());
    }

    @Test
    void blankImageNamespaceMeansSameAsK8sNamespace() {
        ArgumentCaptor<Env> captor = ArgumentCaptor.forClass(Env.class);
        EnvDTO dto = controller.createEnv(request("  "));
        verify(envMapper).insert(captor.capture());
        assertNull(captor.getValue().getImageNamespace());
        assertEquals("ruoyi-test", dto.getEffectiveImageNamespace());
    }

    @Test
    void invalidImageNamespaceIsRejected() {
        BusinessException e = assertThrows(BusinessException.class, () -> controller.createEnv(request("RuoYi/App")));
        assertTrue(e.getMessage().startsWith("镜像命名空间"), e.getMessage());
        verify(envMapper, never()).insert(any(Env.class));
    }

    @Test
    void updateWithoutTheFieldKeepsIt() {
        controller.updateEnv(3L, request(null));
        assertEquals("ruoyi", stored.getImageNamespace());
    }

    @Test
    void updateWithEmptyValueClearsIt() {
        EnvDTO dto = controller.updateEnv(3L, request(""));
        assertNull(stored.getImageNamespace());
        assertEquals("ruoyi-test", dto.getEffectiveImageNamespace());
    }

    @Test
    void listShowsTheEffectiveImageNamespace() {
        Env plain = new Env();
        plain.setId(4L);
        plain.setName("dev");
        plain.setK8sNamespace("ruoyi-dev");
        when(envMapper.selectList(any())).thenReturn(Arrays.asList(stored, plain));
        assertEquals(Arrays.asList("ruoyi", "ruoyi-dev"),
                Arrays.asList(controller.listEnvs().get(0).getEffectiveImageNamespace(),
                        controller.listEnvs().get(1).getEffectiveImageNamespace()));
    }

    @Test
    void missingRegistryProjectOnlyWarns() {
        EnvDTO dto = controller.createEnv(request("ruoyi-prod"));
        verify(envMapper).insert(any(Env.class));
        assertTrue(dto.getImageNamespaceWarning().contains("ruoyi-prod"), dto.getImageNamespaceWarning());
    }

    @Test
    void noWarningWhenTheRegistryCannotBeListed() {
        when(imageRegistryService.listNamespaces()).thenThrow(new RegistryException("连不上"));
        assertNull(controller.createEnv(request("ruoyi-prod")).getImageNamespaceWarning());

        when(imageRegistryService.supportsBrowse()).thenReturn(false);
        assertNull(controller.createEnv(request("ruoyi-prod")).getImageNamespaceWarning(), "通用 v2 仓库没有项目的概念");
    }

    @Test
    void noRegistryCheckWithoutImageNamespace() {
        controller.createEnv(request(null));
        verify(imageRegistryService, never()).listNamespaces();
    }
}
