package com.opsflow.service.impl.pipeline;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.service.ProjectAccessService;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 上线任务创建的 CD Job 重跑也要校验「能操作该服务」：项目只读成员不能重跑（含生产部署）。
 */
class PipelineRebuildManagedJobAccessTest {

    private PipelineRebuildService rebuild;
    private ProjectAccessService projectAccessService;
    private BuildJobLifecycleNotifier lifecycleNotifier;

    @BeforeEach
    void setUp() {
        rebuild = MockInjector.inject(new PipelineRebuildService());
        BuildJobMapper buildJobMapper = MockInjector.field(rebuild, "buildJobMapper");
        projectAccessService = MockInjector.field(rebuild, "projectAccessService");
        lifecycleNotifier = MockInjector.field(rebuild, "lifecycleNotifier");

        BuildJob managed = new BuildJob();
        managed.setId(40L);
        managed.setServiceId(7L);
        managed.setEnvId(3L);
        managed.setDeployTaskId(99L);
        when(buildJobMapper.selectById(40L)).thenReturn(managed);
    }

    @Test
    void 项目只读成员不能重跑上线任务创建的CDJob() {
        doThrow(new BusinessException("无权操作该服务")).when(projectAccessService).assertCanOperateService(7L);

        assertThrows(BusinessException.class, () -> rebuild.rebuildPipelineJob(40L));
        verify(lifecycleNotifier, never()).retryManagedJob(any(BuildJob.class));
    }
}
