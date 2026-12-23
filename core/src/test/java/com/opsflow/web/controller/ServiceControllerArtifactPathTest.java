package com.opsflow.web.controller;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.opsflow.api.dto.ServiceDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.ProjectMapper;
import com.opsflow.dao.mapper.ServiceMapper;
import com.opsflow.dao.model.Project;
import com.opsflow.dao.model.Service;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 服务的「构建产物」：多模块仓库里本服务的模块目录或 jar 路径，留空自动选择 */
class ServiceControllerArtifactPathTest {

    private ServiceController controller;
    private ServiceMapper serviceMapper;
    private Service stored;

    @BeforeEach
    void setUp() {
        controller = MockInjector.inject(new ServiceController());
        serviceMapper = MockInjector.field(controller, "serviceMapper");
        ProjectMapper projectMapper = MockInjector.field(controller, "projectMapper");
        when(projectMapper.selectById(1L)).thenReturn(new Project());
        stored = new Service();
        stored.setId(5L);
        stored.setName("auth");
        stored.setArtifactPath("ruoyi-auth");
        when(serviceMapper.selectById(5L)).thenReturn(stored);
    }

    private static ServiceDTO valid() {
        ServiceDTO r = new ServiceDTO();
        r.setProjectId(1L);
        r.setName("auth");
        r.setServiceType("backend");
        r.setServicePort(9200);
        r.setGitRepo("https://git.example.com/a/ruoyi-cloud.git");
        return r;
    }

    @Test
    void createSavesTrimmedArtifactPath() {
        ServiceDTO r = valid();
        r.setArtifactPath(" ruoyi-modules/ruoyi-system ");
        ArgumentCaptor<Service> captor = ArgumentCaptor.forClass(Service.class);

        ServiceDTO dto = controller.createService(r);

        verify(serviceMapper).insert(captor.capture());
        assertEquals("ruoyi-modules/ruoyi-system", captor.getValue().getArtifactPath());
        assertEquals("ruoyi-modules/ruoyi-system", dto.getArtifactPath(), "接口返回带上字段，编辑时回显");
    }

    @Test
    void createWithBlankArtifactPathStoresNull() {
        ServiceDTO r = valid();
        r.setArtifactPath("  ");
        ArgumentCaptor<Service> captor = ArgumentCaptor.forClass(Service.class);
        controller.createService(r);
        verify(serviceMapper).insert(captor.capture());
        assertNull(captor.getValue().getArtifactPath());
    }

    @Test
    void createRejectsUnsafeArtifactPath() {
        ServiceDTO r = valid();
        r.setArtifactPath("../x;rm -rf ~");
        BusinessException e = assertThrows(BusinessException.class, () -> controller.createService(r));
        assertTrue(e.getMessage().startsWith("构建产物"), e.getMessage());
        verify(serviceMapper, never()).insert(any(Service.class));
    }

    @Test
    void updateWithoutTheFieldKeepsIt() {
        ServiceDTO partial = new ServiceDTO();
        partial.setServicePort(9201);
        controller.updateService(5L, partial);
        assertEquals("ruoyi-auth", stored.getArtifactPath());
    }

    @Test
    void updateChangesIt() {
        ServiceDTO r = new ServiceDTO();
        r.setArtifactPath("ruoyi-auth/target/ruoyi-auth.jar");
        ServiceDTO dto = controller.updateService(5L, r);
        assertEquals("ruoyi-auth/target/ruoyi-auth.jar", stored.getArtifactPath());
        assertEquals("ruoyi-auth/target/ruoyi-auth.jar", dto.getArtifactPath());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void updateWithEmptyValueClearsIt() {
        ServiceDTO r = new ServiceDTO();
        r.setArtifactPath("");
        ServiceDTO dto = controller.updateService(5L, r);
        assertNull(dto.getArtifactPath());
        // updateById 忽略 null，清空要显式写 artifact_path = NULL
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(serviceMapper, atLeastOnce()).update(isNull(), captor.capture());
        List<Wrapper> wrappers = captor.getAllValues();
        assertTrue(wrappers.stream().anyMatch(w -> String.valueOf(w.getSqlSet()).contains("artifact_path")),
                "应显式清空 artifact_path");
    }

    @Test
    void updateRejectsUnsafeArtifactPath() {
        ServiceDTO r = new ServiceDTO();
        r.setArtifactPath("/etc/passwd");
        assertThrows(BusinessException.class, () -> controller.updateService(5L, r));
        verify(serviceMapper, never()).updateById(any(Service.class));
    }
}
