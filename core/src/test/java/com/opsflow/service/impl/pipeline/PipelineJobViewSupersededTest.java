package com.opsflow.service.impl.pipeline;

import com.opsflow.api.dto.PipelineJobViewDTO;
import com.opsflow.common.constant.BuildStatus;
import com.opsflow.dao.model.BuildJob;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Field;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Job 列表要带「已作废」标记：上线任务解锁后，解锁前的 CD 模块仍保留在列表里便于审计，但不再参与发布。
 */
class PipelineJobViewSupersededTest {

    private PipelineJobQueryService service;
    private PipelineJobSupport support;

    @BeforeEach
    void setUp() {
        service = new PipelineJobQueryService();
        for (Field field : PipelineJobQueryService.class.getDeclaredFields()) {
            if (field.isAnnotationPresent(Autowired.class)) {
                ReflectionTestUtils.setField(service, field.getName(), mock(field.getType()));
            }
        }
        support = (PipelineJobSupport) ReflectionTestUtils.getField(service, "support");
    }

    private BuildJob cdJob(boolean superseded) {
        BuildJob job = new BuildJob();
        job.setId(11L);
        job.setDeployTaskId(1L);
        job.setStatus(BuildStatus.FAILED);
        if (superseded) {
            ReflectionTestUtils.setField(job, "supersededAt", LocalDateTime.now());
        }
        when(support.isManagedJob(job)).thenReturn(true);
        return job;
    }

    @Test
    void 作废的模块带作废标记() {
        BuildJob job = cdJob(true);

        PipelineJobViewDTO dto = service.toTaskView(job, job);

        assertEquals(Boolean.TRUE, ReflectionTestUtils.getField(dto, "superseded"));
    }

    @Test
    void 未作废的模块不带作废标记() {
        BuildJob job = cdJob(false);

        PipelineJobViewDTO dto = service.toTaskView(job, job);

        assertEquals(Boolean.FALSE, ReflectionTestUtils.getField(dto, "superseded"));
    }
}
