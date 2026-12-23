package com.opsflow.web.controller;

import com.opsflow.api.dto.GitRefBatchRequest;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.service.PermissionService;
import com.opsflow.service.ServiceGitRefService;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.servlet.http.HttpSession;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** 拉分支接口：不能拿任意仓库地址去换组件凭据、看别的项目的仓库 */
class ServiceControllerGitRefsTest {

    private ServiceController controller;
    private ServiceGitRefService serviceGitRefService;
    private PermissionService permissionService;
    private final HttpSession session = mock(HttpSession.class);

    @BeforeEach
    void setUp() {
        controller = MockInjector.inject(new ServiceController());
        serviceGitRefService = MockInjector.field(controller, "serviceGitRefService");
        permissionService = MockInjector.field(controller, "permissionService");
    }

    @Test
    void 直接传仓库地址但没指定组件时拒绝() {
        assertThrows(BusinessException.class,
            () -> controller.listGitRefs(null, "http://evil.example/qa/demo.git", "branch", null, session));
        verifyNoInteractions(serviceGitRefService);
    }

    @Test
    void 直接传仓库地址需要服务管理权限() {
        when(permissionService.hasAnyPermission(any(), eq("service:manage"))).thenReturn(false);
        BusinessException e = assertThrows(BusinessException.class,
            () -> controller.listGitRefs(null, "https://git.example.com/qa/demo.git", "branch", 7L, session));
        assertTrue(e.getMessage().contains("服务管理"));
        verifyNoInteractions(serviceGitRefService);

        when(permissionService.hasAnyPermission(any(), eq("service:manage"))).thenReturn(true);
        controller.listGitRefs(null, "https://git.example.com/qa/demo.git", "branch", 7L, session);
        verify(serviceGitRefService).listRefsForRepo("https://git.example.com/qa/demo.git", "branch", 7L);
    }

    @Test
    void 传serviceId时按服务查询并忽略仓库地址和组件() {
        controller.listGitRefs(5L, "http://evil.example/qa/demo.git", "tag", 9L, session);
        verify(serviceGitRefService).listRefsForService(5L, "tag");
        verifyNoMoreInteractions(serviceGitRefService);
        verifyNoInteractions(permissionService);
    }

    @Test
    void 既没有serviceId也没有仓库地址时拒绝() {
        assertThrows(BusinessException.class, () -> controller.listGitRefs(null, " ", "branch", null, session));
        verifyNoInteractions(serviceGitRefService);
    }

    @Test
    void 批量接口只传仓库地址时拒绝() {
        GitRefBatchRequest.GitRefQuery query = new GitRefBatchRequest.GitRefQuery();
        query.setGitRepo("http://evil.example/qa/demo.git");
        query.setType("branch");
        GitRefBatchRequest request = new GitRefBatchRequest();
        request.setQueries(Collections.singletonList(query));

        assertThrows(BusinessException.class, () -> controller.listGitRefsBatch(request));
        verifyNoInteractions(serviceGitRefService);
    }
}
