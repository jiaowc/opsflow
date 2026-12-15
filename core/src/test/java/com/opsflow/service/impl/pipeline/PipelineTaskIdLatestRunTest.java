package com.opsflow.service.impl.pipeline;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.opsflow.api.dto.PipelineStageDTO;
import com.opsflow.common.constant.BuildStatus;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.BuildJobStageMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.BuildJobStage;
import com.opsflow.service.impl.PipelineRunServiceImpl;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 接口用任务 id（任务列表里的 id，即任务第一次运行那条记录的 id）查状态、阶段、阶段日志时，
 * 要看最新一次运行，而不是一直停在第一次运行的结果上。
 * 场景：任务 1 第一次运行（记录 1）超时失败，重跑生成记录 9 全部成功；任务 2 第二次运行（记录 10）失败。
 */
class PipelineTaskIdLatestRunTest {

    private PipelineJobQueryService queryService;
    private PipelineStageLogService stageLogService;
    private PipelineJobSupport support;
    private BuildJobMapper buildJobMapper;
    private BuildJobStageMapper stageMapper;

    private final BuildJob first = job(1L, BuildStatus.FAILED, null);
    private final BuildJob rerun = job(9L, BuildStatus.SUCCESS, null);
    private final BuildJob task2 = job(2L, BuildStatus.FAILED, null);
    private final BuildJob task2Run2 = job(10L, BuildStatus.FAILED, null);

    @BeforeEach
    void setUp() {
        support = mock(PipelineJobSupport.class);
        buildJobMapper = mock(BuildJobMapper.class);
        stageMapper = mock(BuildJobStageMapper.class);
        queryService = wire(new PipelineJobQueryService());
        stageLogService = wire(new PipelineStageLogService());

        when(support.isManagedJob(any())).thenAnswer(inv -> {
            BuildJob j = inv.getArgument(0);
            return j != null && j.getDeployTaskId() != null;
        });
        for (BuildJob j : Arrays.asList(first, rerun, task2, task2Run2)) {
            when(buildJobMapper.selectById(j.getId())).thenReturn(j);
        }
        when(support.resolveAnchorJob(first)).thenReturn(first);
        when(support.resolveAnchorJob(rerun)).thenReturn(first);
        when(support.resolveLatestJobInGroup(first)).thenReturn(rerun);
        when(support.resolveAnchorJob(task2)).thenReturn(task2);
        when(support.resolveAnchorJob(task2Run2)).thenReturn(task2);
        when(support.resolveLatestJobInGroup(task2)).thenReturn(task2Run2);

        // 阶段按 build_job_id 返回：记录 1 第 3 步失败，记录 9 全部成功
        when(stageMapper.selectList(any())).thenAnswer(inv -> {
            QueryWrapper<BuildJobStage> w = inv.getArgument(0);
            w.getCustomSqlSegment(); // 参数在生成 SQL 片段时才填入
            Map<String, Object> params = w.getParamNameValuePairs();
            if (params.containsValue(1L)) {
                return Arrays.asList(stage(17L, 1L, 1, "SUCCESS"), stage(18L, 1L, 2, "SUCCESS"), stage(19L, 1L, 3, "FAILURE"));
            }
            if (params.containsValue(9L)) {
                return Arrays.asList(stage(31L, 9L, 1, "SUCCESS"), stage(32L, 9L, 2, "SUCCESS"), stage(33L, 9L, 3, "SUCCESS"));
            }
            return Collections.emptyList();
        });
        BuildJobStage log45 = stage(45L, 10L, 3, "FAILURE");
        log45.setErrorMessage("docker login 失败");
        when(stageMapper.selectById(45L)).thenReturn(log45);
    }

    @Test
    void 用任务id查状态_返回最新一次运行的结果() {
        Map<String, Object> status = queryService.getBuildRunStatus(1L);

        assertEquals(BuildStatus.SUCCESS, status.get("status"));
        assertEquals(9L, status.get("jobId"));
        assertEquals(1L, status.get("taskId"));
        assertEquals(Arrays.asList("SUCCESS", "SUCCESS", "SUCCESS"), statuses(stagesOf(status)));
    }

    @Test
    void 重跑刚开始时用任务id查状态_是运行中而不是上一次的FAILED() {
        rerun.setStatus(BuildStatus.BUILDING);

        Map<String, Object> status = queryService.getBuildRunStatus(1L);

        assertEquals(BuildStatus.BUILDING, status.get("status"));
        assertEquals(Boolean.TRUE, status.get("building"));
    }

    @Test
    void 用某次运行的id查状态_仍是那一次() {
        Map<String, Object> status = queryService.getBuildRunStatus(9L);

        assertEquals(9L, status.get("jobId"));
        assertEquals(1L, status.get("taskId"));
        assertEquals(BuildStatus.SUCCESS, status.get("status"));
    }

    @Test
    void 用任务id查阶段列表_返回最新一次运行的阶段() {
        // 走接口实际调用的 PipelineRunServiceImpl.getBuildStages（GET /api/pipeline-run/{id}/stages）
        PipelineRunServiceImpl runService = new PipelineRunServiceImpl();
        for (Field field : PipelineRunServiceImpl.class.getDeclaredFields()) {
            if (field.getType() == PipelineJobQueryService.class) {
                ReflectionTestUtils.setField(runService, field.getName(), queryService);
            }
        }
        MockInjector.inject(runService);

        List<PipelineStageDTO> stages = runService.getBuildStages(1L);

        assertEquals(Arrays.asList("SUCCESS", "SUCCESS", "SUCCESS"), statuses(stages));
        assertEquals("31", stages.get(0).getId());
    }

    @Test
    void 上线任务的CD记录不按任务组解析() {
        BuildJob cd = job(50L, BuildStatus.FAILED, 7L);
        BuildJob otherCd = job(51L, BuildStatus.SUCCESS, 8L);
        when(buildJobMapper.selectById(50L)).thenReturn(cd);
        when(support.resolveAnchorJob(cd)).thenReturn(cd);
        when(support.resolveLatestJobInGroup(cd)).thenReturn(otherCd);

        Map<String, Object> status = queryService.getBuildRunStatus(50L);

        assertEquals(50L, status.get("jobId"));
        assertEquals(BuildStatus.FAILED, status.get("status"));
    }

    @Test
    void 用任务id查同一任务另一次运行的阶段日志_能查到() {
        Map<String, Object> log = stageLogService.getStageLogDetail(2L, 45L, 0L);

        assertEquals("docker login 失败", log.get("log"));
        assertEquals("FAILURE", log.get("status"));
    }

    @Test
    void 别的任务的阶段日志_仍然查不到() {
        Map<String, Object> log = stageLogService.getStageLogDetail(1L, 45L, 0L);

        assertEquals("阶段不存在", log.get("log"));
    }

    @Test
    void 用运行id查自己的阶段日志_不变() {
        Map<String, Object> log = stageLogService.getStageLogDetail(10L, 45L, 0L);

        assertNotEquals("阶段不存在", log.get("log"));
    }

    /** 按类型把共用的 mock 注入 @Autowired 字段，其余字段注入独立 mock */
    private <T> T wire(T target) {
        for (Field field : target.getClass().getDeclaredFields()) {
            if (!field.isAnnotationPresent(Autowired.class)) {
                continue;
            }
            if (field.getType() == PipelineJobSupport.class) {
                ReflectionTestUtils.setField(target, field.getName(), support);
            } else if (field.getType() == BuildJobMapper.class) {
                ReflectionTestUtils.setField(target, field.getName(), buildJobMapper);
            } else if (field.getType() == BuildJobStageMapper.class) {
                ReflectionTestUtils.setField(target, field.getName(), stageMapper);
            }
        }
        return MockInjector.inject(target);
    }

    @SuppressWarnings("unchecked")
    private static List<PipelineStageDTO> stagesOf(Map<String, Object> status) {
        return (List<PipelineStageDTO>) status.get("stages");
    }

    private static List<String> statuses(List<PipelineStageDTO> stages) {
        return stages.stream().map(PipelineStageDTO::getStatus).collect(Collectors.toList());
    }

    private static BuildJob job(Long id, String status, Long deployTaskId) {
        BuildJob job = new BuildJob();
        job.setId(id);
        job.setTaskName("ruoyi-" + id);
        job.setStatus(status);
        job.setDeployTaskId(deployTaskId);
        return job;
    }

    private static BuildJobStage stage(Long id, Long jobId, int order, String status) {
        BuildJobStage stage = new BuildJobStage();
        stage.setId(id);
        stage.setBuildJobId(jobId);
        stage.setStepOrder(order);
        stage.setStepName("步骤" + order);
        stage.setStatus(status);
        return stage;
    }
}
