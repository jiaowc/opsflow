package com.opsflow.web.controller;

import com.opsflow.api.dto.ServiceDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.mapper.ProjectMapper;
import com.opsflow.dao.mapper.ServiceMapper;
import com.opsflow.dao.model.Component;
import com.opsflow.dao.model.Project;
import com.opsflow.dao.model.Service;
import com.opsflow.service.util.GitRepoPathResolver;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 服务可以关联通用 Git 组件（type=git，如 Gitee、GitCode 上的仓库），不再只认 GitLab / GitHub。
 */
class ServiceControllerGenericGitTest {

    private ServiceController controller;
    private ServiceMapper serviceMapper;
    private ComponentMapper componentMapper;

    @BeforeEach
    void setUp() {
        controller = MockInjector.inject(new ServiceController());
        serviceMapper = MockInjector.field(controller, "serviceMapper");
        componentMapper = MockInjector.field(controller, "componentMapper");
        ProjectMapper projectMapper = MockInjector.field(controller, "projectMapper");
        when(projectMapper.selectById(1L)).thenReturn(new Project());
    }

    private static Component component(Long id, String type, String url) {
        Component c = new Component();
        c.setId(id);
        c.setType(type);
        c.setStatus(1);
        c.setUrl(url);
        return c;
    }

    private static ServiceDTO withComponent(Long componentId, String repoPath) {
        ServiceDTO r = new ServiceDTO();
        r.setProjectId(1L);
        r.setName("ruoyi-gateway");
        r.setServiceType("backend");
        r.setServicePort(8080);
        r.setComponentId(componentId);
        r.setGitRepoPath(repoPath);
        return r;
    }

    @Test
    void 通用Git是Git类组件() {
        assertTrue(GitRepoPathResolver.isGitComponentType("git"));
        assertTrue(GitRepoPathResolver.isGitComponentType(" Git "));
        assertTrue(GitRepoPathResolver.isGitComponentType("gitlab"));
        assertTrue(GitRepoPathResolver.isGitComponentType("github"));
        assertFalse(GitRepoPathResolver.isGitComponentType("harbor"));
        assertFalse(GitRepoPathResolver.isGitComponentType(null));
    }

    @Test
    void 关联通用Git组件建服务() {
        when(componentMapper.selectById(31L)).thenReturn(component(31L, "git", "https://gitcode.com"));

        controller.createService(withComponent(31L, "yangzongzhuan/RuoYi-Cloud.git"));

        ArgumentCaptor<Service> captor = ArgumentCaptor.forClass(Service.class);
        verify(serviceMapper).insert(captor.capture());
        assertEquals(31L, captor.getValue().getComponentId());
        assertEquals("https://gitcode.com/yangzongzhuan/RuoYi-Cloud.git", captor.getValue().getGitRepo());
    }

    @Test
    void 解析仓库地址接口接受通用Git组件() {
        when(componentMapper.selectById(31L)).thenReturn(component(31L, "git", "https://gitee.com/"));

        Map<String, Object> result = controller.resolveGitRepo(31L, "y_project/RuoYi-Cloud.git");

        assertEquals(Boolean.TRUE, result.get("success"), String.valueOf(result));
        assertEquals("https://gitee.com/y_project/RuoYi-Cloud.git", result.get("gitRepo"));
    }

    @Test
    void 非Git类组件仍然拒绝并说明支持哪些类型() {
        when(componentMapper.selectById(32L)).thenReturn(component(32L, "harbor", "https://harbor.example.com"));

        BusinessException e = assertThrows(BusinessException.class,
                () -> controller.createService(withComponent(32L, "a/b.git")));
        assertTrue(e.getMessage().contains("通用 Git"), e.getMessage());
    }
}
