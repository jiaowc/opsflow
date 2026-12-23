package com.opsflow.service.impl;

import com.opsflow.api.dto.GitRefBatchRequest;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.exception.NotFoundException;
import com.opsflow.dao.model.Component;
import com.opsflow.integration.git.GitCredentialService;
import com.opsflow.integration.git.GitRefService;
import com.opsflow.service.BuildService;
import com.opsflow.service.ProjectAccessService;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 拉分支：按服务查要校验项目，按仓库地址查要求组件地址一致 */
class ServiceGitRefServiceImplTest {

    private ServiceGitRefServiceImpl service;
    private GitRefService gitRefService;
    private GitCredentialService gitCredentialService;
    private BuildService buildService;
    private ProjectAccessService projectAccessService;

    @BeforeEach
    void setUp() {
        service = MockInjector.inject(new ServiceGitRefServiceImpl());
        gitRefService = MockInjector.field(service, "gitRefService");
        gitCredentialService = MockInjector.field(service, "gitCredentialService");
        buildService = MockInjector.field(service, "buildService");
        projectAccessService = MockInjector.field(service, "projectAccessService");
    }

    @Test
    void 按服务查询复用带项目校验的实现() {
        when(buildService.getBranches(5L, "tag")).thenReturn(Collections.singletonList("v1.0.0"));
        assertEquals(Collections.singletonList("v1.0.0"), service.listRefsForService(5L, "tag"));

        doThrow(new BusinessException("无权访问该服务所属项目，请联系项目管理员添加成员"))
            .when(buildService).getBranches(6L, "branch");
        assertThrows(BusinessException.class, () -> service.listRefsForService(6L, "branch"));
        verifyNoInteractions(gitRefService);
    }

    @Test
    void 按仓库地址查询时仓库与组件地址不一致就拒绝且不发请求() {
        when(gitCredentialService.resolveComponentForRepo("http://evil.example/qa/demo.git", 7L)).thenReturn(null);

        BusinessException e = assertThrows(BusinessException.class,
            () -> service.listRefsForRepo(" http://evil.example/qa/demo.git ", "branch", 7L));
        assertEquals("仓库地址与 Git 组件地址不一致，或组件不存在、已禁用、不是 Git 类组件（GitLab、GitHub、通用 Git）", e.getMessage());
        verifyNoInteractions(gitRefService);
    }

    @Test
    void 按仓库地址查询必须指定组件() {
        assertThrows(BusinessException.class, () -> service.listRefsForRepo("https://git.example.com/qa/demo.git", "branch", null));
        verifyNoInteractions(gitRefService, gitCredentialService);
    }

    @Test
    void 按仓库地址查询地址一致时才去拉() {
        when(gitCredentialService.resolveComponentForRepo("https://git.example.com/qa/demo.git", 7L)).thenReturn(new Component());
        when(gitRefService.listRefs("https://git.example.com/qa/demo.git", "branch", 7L)).thenReturn(Arrays.asList("main", "dev"));

        assertEquals(Arrays.asList("main", "dev"), service.listRefsForRepo("https://git.example.com/qa/demo.git", "branch", 7L));
    }

    @Test
    void 批量查询跳过看不到和不存在的服务() {
        when(projectAccessService.canViewService(1L)).thenReturn(true);
        when(projectAccessService.canViewService(2L)).thenReturn(false);
        when(projectAccessService.canViewService(3L)).thenReturn(true);
        when(buildService.getBranches(1L, "branch")).thenReturn(Collections.singletonList("main"));
        when(buildService.getBranches(3L, "branch")).thenThrow(new NotFoundException("服务不存在"));

        Map<String, List<String>> result = service.listRefsBatch(Arrays.asList(query(1L, null), query(2L, "branch"),
            query(3L, "branch"), query(1L, "BRANCH")));

        assertEquals(Collections.singletonMap("1|branch", Collections.singletonList("main")), result);
        verify(buildService, never()).getBranches(2L, "branch");
        verifyNoInteractions(gitRefService);
    }

    @Test
    void 批量查询有一项只传仓库地址就整体拒绝() {
        GitRefBatchRequest.GitRefQuery legacy = new GitRefBatchRequest.GitRefQuery();
        legacy.setGitRepo("http://evil.example/qa/demo.git");

        assertThrows(BusinessException.class, () -> service.listRefsBatch(Arrays.asList(query(1L, "branch"), legacy)));
        verify(buildService, never()).getBranches(anyLong(), anyString());
        verify(projectAccessService, never()).canViewService(any());
    }

    private static GitRefBatchRequest.GitRefQuery query(Long serviceId, String type) {
        GitRefBatchRequest.GitRefQuery q = new GitRefBatchRequest.GitRefQuery();
        q.setServiceId(serviceId);
        q.setType(type);
        return q;
    }
}
