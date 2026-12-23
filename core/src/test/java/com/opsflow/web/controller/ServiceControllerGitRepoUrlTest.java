package com.opsflow.web.controller;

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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 不选组件、直接填仓库地址建服务时，只接受 http(s)、ssh:// 和 user@host:path（存疑第 8 条）：
 * 以 - 开头的地址会被 git 当成参数，file:// 和本地路径能读平台机或构建节点上别的仓库。
 */
class ServiceControllerGitRepoUrlTest {

    private ServiceController controller;
    private ServiceMapper serviceMapper;

    @BeforeEach
    void setUp() {
        controller = MockInjector.inject(new ServiceController());
        serviceMapper = MockInjector.field(controller, "serviceMapper");
        ProjectMapper projectMapper = MockInjector.field(controller, "projectMapper");
        when(projectMapper.selectById(1L)).thenReturn(new Project());
    }

    private static ServiceDTO withRepo(String gitRepo) {
        ServiceDTO r = new ServiceDTO();
        r.setProjectId(1L);
        r.setName("order");
        r.setServiceType("backend");
        r.setServicePort(8080);
        r.setGitRepo(gitRepo);
        return r;
    }

    @Test
    void 拒绝会被当成参数或读本机仓库的地址() {
        String[] bad = {
            "--upload-pack=touch /tmp/opsflow-pwned",
            "-uhttps://git.example.com/a.git",
            "file:///data/opsflow/workspace/other/.git",
            "/data/opsflow/workspace/other",
            "../other",
            "ext::sh -c touch% /tmp/x",
            "git@host:a.git --upload-pack=x",
            "https://git.example.com/a.git\nhttps://evil.example"
        };
        for (String repo : bad) {
            assertThrows(BusinessException.class, () -> controller.createService(withRepo(repo)), repo);
        }
        verify(serviceMapper, never()).insert(any(Service.class));
    }

    @Test
    void 接受httpSsh和scp格式() {
        String[] good = {
            "https://git.example.com/a/order.git",
            "http://10.0.0.5:8929/a/order.git",
            "ssh://git@git.example.com:2222/a/order.git",
            "git@git.example.com:a/order.git"
        };
        for (String repo : good) {
            ArgumentCaptor<Service> captor = ArgumentCaptor.forClass(Service.class);
            controller.createService(withRepo(repo));
            verify(serviceMapper, org.mockito.Mockito.atLeastOnce()).insert(captor.capture());
            assertEquals(repo, captor.getValue().getGitRepo());
        }
    }
}
