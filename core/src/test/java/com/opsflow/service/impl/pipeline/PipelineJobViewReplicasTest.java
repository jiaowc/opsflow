package com.opsflow.service.impl.pipeline;

import com.opsflow.api.dto.PipelineJobViewDTO;
import com.opsflow.common.constant.BuildStatus;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.Env;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 流水线任务列表 / 详情返回副本数：任务设置的值、实际生效值及来源，前端据此显示「跟随环境（3）」 */
class PipelineJobViewReplicasTest {

    private PipelineJobQueryService service;
    private PipelineJobSupport support;
    private EnvMapper envMapper;
    private Env env;

    @BeforeEach
    void setUp() {
        service = new PipelineJobQueryService();
        for (Field field : PipelineJobQueryService.class.getDeclaredFields()) {
            if (field.isAnnotationPresent(Autowired.class)) {
                ReflectionTestUtils.setField(service, field.getName(), mock(field.getType()));
            }
        }
        support = (PipelineJobSupport) ReflectionTestUtils.getField(service, "support");
        envMapper = (EnvMapper) ReflectionTestUtils.getField(service, "envMapper");
        env = new Env();
        env.setId(3L);
        env.setName("test");
        when(envMapper.selectById(3L)).thenReturn(env);
    }

    private BuildJob job(Integer replicas) {
        BuildJob job = new BuildJob();
        job.setId(11L);
        job.setEnvId(3L);
        job.setStatus(BuildStatus.SUCCESS);
        job.setReplicas(replicas);
        return job;
    }

    @Test
    void emptyTaskFollowsEnv() {
        env.setDefaultReplicas(3);
        PipelineJobViewDTO dto = service.toTaskView(job(null), job(null));
        assertNull(dto.getReplicas());
        assertEquals(3, dto.getEffectiveReplicas());
        assertEquals("env", dto.getReplicasSource());
    }

    @Test
    void nothingSetIsOne() {
        PipelineJobViewDTO dto = service.toTaskView(job(null), job(null));
        assertEquals(1, dto.getEffectiveReplicas());
        assertEquals("default", dto.getReplicasSource());
    }

    @Test
    void taskValueUsesTheLatestRow() {
        env.setDefaultReplicas(3);
        PipelineJobViewDTO dto = service.toTaskView(job(null), job(5));
        assertEquals(5, dto.getReplicas());
        assertEquals(5, dto.getEffectiveReplicas());
        assertEquals("task", dto.getReplicasSource());
    }

    @Test
    void legacyBuildParameterCountsAsTaskValue() {
        Map<String, String> legacy = new HashMap<>();
        legacy.put("replicas", "2");
        when(support.parseBuildParamMap(any())).thenReturn(legacy);
        PipelineJobViewDTO dto = service.toTaskView(job(null), job(null));
        assertEquals(2, dto.getReplicas());
        assertEquals("task", dto.getReplicasSource());
    }

    @Test
    void managedRecordReportsItsOwnSource() {
        BuildJob cd = job(4);
        cd.setDeployTaskId(1L);
        when(support.isManagedJob(cd)).thenReturn(true);
        PipelineJobViewDTO dto = service.toTaskView(cd, cd);
        assertEquals(4, dto.getEffectiveReplicas());
        assertEquals("deployTask", dto.getReplicasSource());
    }
}
