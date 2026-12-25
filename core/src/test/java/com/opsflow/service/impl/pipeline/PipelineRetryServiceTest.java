package com.opsflow.service.impl.pipeline;

import com.opsflow.api.dto.PipelineRetryOptionsDTO;
import com.opsflow.api.dto.PipelineStepDTO;
import com.opsflow.common.constant.BuildStatus;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.BuildJobStageMapper;
import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.BuildJobStage;
import com.opsflow.dao.model.BuildNode;
import com.opsflow.dao.model.Env;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.integration.pipeline.StageLogStore;
import com.opsflow.service.PipelineStepResolveService;
import com.opsflow.service.ProjectAccessService;
import com.opsflow.spi.ProdDeployPolicy;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 在原记录上从某一步重新运行：检查能不能重跑，前面的阶段保持原样，后面的阶段重置为等待，
 * 在原日志后面写一行分隔，记录状态改回构建中并重新派发。
 */
class PipelineRetryServiceTest {

    private PipelineRetryService service;
    private BuildJobMapper buildJobMapper;
    private BuildJobStageMapper stageMapper;
    private BuildNodeMapper buildNodeMapper;
    private PipelineJobSupport support;
    private PipelineStepResolveService resolve;
    private PipelineJobRunner runner;
    private StageLogStore stageLogStore;
    private ProdDeployPolicy prodDeployPolicy;
    private PipelineNodePreflight preflight;
    private ProjectAccessService projectAccessService;

    private BuildJob job;
    private Pipeline pipeline;
    private Env env;
    private List<BuildJobStage> stages;
    private List<PipelineStepDTO> templateSteps;
    private Map<String, String> buildParams;

    @BeforeEach
    void setUp() throws Exception {
        service = MockInjector.inject(new PipelineRetryService());
        buildJobMapper = MockInjector.field(service, "buildJobMapper");
        stageMapper = MockInjector.field(service, "buildJobStageMapper");
        buildNodeMapper = MockInjector.field(service, "buildNodeMapper");
        support = MockInjector.field(service, "support");
        resolve = MockInjector.field(service, "pipelineStepResolveService");
        runner = MockInjector.field(service, "runner");
        stageLogStore = MockInjector.field(service, "stageLogStore");
        prodDeployPolicy = MockInjector.field(service, "prodDeployPolicy");
        preflight = MockInjector.field(service, "pipelineNodePreflight");
        projectAccessService = MockInjector.field(service, "projectAccessService");
        PipelineMapper pipelineMapper = MockInjector.field(service, "pipelineMapper");
        EnvMapper envMapper = MockInjector.field(service, "envMapper");

        job = new BuildJob();
        job.setId(30L);
        job.setJobNumber("BUILD-30");
        job.setServiceId(1L);
        job.setEnvId(10L);
        job.setPipelineTemplateId(5L);
        job.setStatus(BuildStatus.FAILED);
        job.setErrorMessage("推送失败");
        job.setBuildNodeId(3L);
        job.setRetryCount(0);
        when(buildJobMapper.selectById(30L)).thenReturn(job);

        pipeline = new Pipeline();
        pipeline.setId(5L);
        pipeline.setName("backend-pipeline");
        pipeline.setStatus(1);
        pipeline.setStepsConfig("[]");
        when(pipelineMapper.selectById(5L)).thenReturn(pipeline);
        env = new Env();
        env.setId(10L);
        env.setName("dev");
        when(envMapper.selectById(10L)).thenReturn(env);
        BuildNode node = new BuildNode();
        node.setId(3L);
        when(buildNodeMapper.selectById(3L)).thenReturn(node);

        stages = new ArrayList<>(Arrays.asList(
                stage(301L, 1, "clean_workspace", "清理空间", "SUCCESS", "{}"),
                stage(302L, 2, "checkout", "拉取代码", "SUCCESS", "{\"commitId\":\"abc\"}"),
                stage(303L, 3, "push_image", "上传镜像", "FAILURE", null),
                stage(304L, 4, "deploy", "开始部署", "PENDING", null)));
        stages.get(2).setLogPath("30/303.log");
        stages.get(2).setErrorMessage("unauthorized");
        when(stageMapper.selectList(any())).thenReturn(stages);

        templateSteps = new ArrayList<>(Arrays.asList(
                step(1, "clean_workspace"), step(2, "checkout"), step(3, "push_image"), step(4, "deploy")));
        when(support.parseSteps(anyString())).thenAnswer(inv -> templateSteps);
        when(resolve.resolveSteps(any())).thenAnswer(inv -> inv.getArgument(0));
        buildParams = new HashMap<>();
        when(support.parseBuildParamMap(any())).thenAnswer(inv -> buildParams);
        when(support.getCurrentUsername()).thenReturn("admin");
        when(stageLogStore.exists(anyString())).thenReturn(true);
    }

    private static BuildJobStage stage(long id, int order, String type, String name, String status, String output) {
        BuildJobStage s = new BuildJobStage();
        s.setId(id);
        s.setBuildJobId(30L);
        s.setStepOrder(order);
        s.setStepType(type);
        s.setStepName(name);
        s.setStatus(status);
        s.setOutputData(output);
        s.setDurationMs(1000L);
        return s;
    }

    private static PipelineStepDTO step(int order, String type) {
        PipelineStepDTO s = new PipelineStepDTO();
        s.setOrder(order);
        s.setStepType(type);
        return s;
    }

    private String rejectReason(int fromStep) {
        return assertThrows(BusinessException.class, () -> service.retryFromStep(30L, fromStep)).getMessage();
    }

    @Test
    void retryFromFailedStepResetsLaterStagesAndRelaunches() {
        service.retryFromStep(30L, 3);

        assertEquals("SUCCESS", stages.get(0).getStatus());
        assertEquals("{\"commitId\":\"abc\"}", stages.get(1).getOutputData(), "前面的阶段保持原样");
        assertEquals("PENDING", stages.get(2).getStatus());
        assertNull(stages.get(2).getErrorMessage());
        assertNull(stages.get(2).getDurationMs());
        assertEquals("PENDING", stages.get(3).getStatus());
        assertEquals(BuildStatus.BUILDING, job.getStatus());
        assertNull(job.getErrorMessage());
        assertNull(job.getEndTime());
        assertEquals(Integer.valueOf(1), job.getRetryCount());
        assertEquals(Long.valueOf(3L), job.getBuildNodeId(), "从中间重跑要固定用原来的构建节点");
        verify(stageLogStore).append(eq("30/303.log"), contains("第 2 次执行（admin 于 "));
        verify(stageLogStore).append(eq("30/303.log"), contains("从第 3 步「上传镜像」重新运行"));
        verify(runner).relaunchRetry(30L);
    }

    @Test
    void retryGoesThroughTheSameChecksAsRun() {
        service.retryFromStep(30L, 3);

        verify(support).assertJobEnvAccessible(job);
        verify(projectAccessService).assertCanOperateService(1L);
        verify(support).assertNoRunningBuild(1L, 10L);
        verify(prodDeployPolicy).checkDirectDeploy(env, ProdDeployPolicy.Trigger.REBUILD);
        verify(preflight).assertNodesSelected(eq(pipeline), any(), any());
    }

    @Test
    void successfulRecordCanBeRetriedFromAnyStep() {
        job.setStatus(BuildStatus.SUCCESS);
        stages.get(2).setStatus("SUCCESS");
        stages.get(2).setOutputData("{\"imageFullName\":\"h/dev/demo:1\"}");
        stages.get(3).setStatus("SUCCESS");

        service.retryFromStep(30L, 4);

        assertEquals("SUCCESS", stages.get(2).getStatus());
        assertEquals("PENDING", stages.get(3).getStatus());
        verify(runner).relaunchRetry(30L);
    }

    @Test
    void fromTheFirstStepResetsEverythingAndLetsTheNodeBeChosenAgain() {
        service.retryFromStep(30L, 1);

        assertTrue(stages.stream().allMatch(s -> "PENDING".equals(s.getStatus())));
        assertTrue(stages.stream().allMatch(s -> s.getOutputData() == null));
        assertNull(job.getBuildNodeId(), "从第 1 步重跑重新按负载选构建节点");
        verify(runner).relaunchRetry(30L);
    }

    @Test
    void managedAndRollbackJobsAreNotSupported() {
        job.setDeployTaskId(9L);
        assertTrue(rejectReason(3).contains("上线任务"));

        job.setDeployTaskId(null);
        buildParams.put("rollback", "true");
        assertTrue(rejectReason(3).contains("回滚"));
        verify(runner, never()).relaunchRetry(anyLong());
    }

    @Test
    void runningRecordIsRejected() {
        job.setStatus(BuildStatus.BUILDING);
        assertTrue(rejectReason(3).contains("正在执行"));
    }

    @Test
    void changedTemplateIsRejectedEvenFromTheFirstStep() {
        templateSteps.remove(3);
        assertTrue(rejectReason(3).contains("模版的步骤已修改"));
        assertTrue(rejectReason(1).contains("模版的步骤已修改"));

        templateSteps.add(step(4, "rollback"));
        assertTrue(rejectReason(3).contains("模版的步骤已修改"));
    }

    @Test
    void unknownStepIsRejected() {
        assertTrue(rejectReason(9).contains("步骤不存在"));
    }

    @Test
    void earlierStepMustHaveSucceeded() {
        stages.get(1).setStatus("FAILURE");
        assertTrue(rejectReason(3).contains("第 2 步「拉取代码」没有成功"));
    }

    @Test
    void recordFromBeforeTheUpgradeCanOnlyStartFromTheFirstStep() {
        stages.get(1).setOutputData(null);
        assertTrue(rejectReason(3).contains("升级前"));

        service.retryFromStep(30L, 1);
        verify(runner).relaunchRetry(30L);
    }

    @Test
    void laterRunOfTheSameServiceAndEnvBlocksRetryFromTheMiddle() {
        when(buildJobMapper.selectCount(any())).thenReturn(1L);
        assertTrue(rejectReason(3).contains("之后又运行过"));

        service.retryFromStep(30L, 1);
        verify(runner).relaunchRetry(30L);
    }

    @Test
    void deletedBuildNodeBlocksRetryFromTheMiddle() {
        when(buildNodeMapper.selectById(3L)).thenReturn(null);
        assertTrue(rejectReason(3).contains("构建节点已删除"));

        service.retryFromStep(30L, 1);
        verify(runner).relaunchRetry(30L);
    }

    @Test
    void optionsListEveryStepWithReason() {
        when(buildJobMapper.selectCount(any())).thenReturn(1L);

        PipelineRetryOptionsDTO options = service.getRetryOptions(30L);

        assertEquals(Integer.valueOf(0), options.getRetryCount());
        assertEquals(4, options.getSteps().size());
        PipelineRetryOptionsDTO.StepOption first = options.getSteps().get(0);
        assertEquals(Integer.valueOf(1), first.getOrder());
        assertEquals("清理空间", first.getName());
        assertEquals(Long.valueOf(301L), first.getStageId(), "日志弹窗按阶段 ID 找到对应的步骤");
        assertTrue(first.isRetryable());
        PipelineRetryOptionsDTO.StepOption third = options.getSteps().get(2);
        assertEquals("FAILURE", third.getStatus());
        assertFalse(third.isRetryable());
        assertTrue(third.getReason().contains("之后又运行过"), third.getReason());
        assertEquals(Integer.valueOf(3), options.getDefaultStep(), "默认选中失败的那一步");
    }

    @Test
    void optionsForUnsupportedRecordGiveOneReason() {
        job.setDeployTaskId(9L);

        PipelineRetryOptionsDTO options = service.getRetryOptions(30L);

        assertFalse(options.isRetryable());
        assertTrue(options.getBlockedReason().contains("上线任务"));
        assertFalse(options.isRunning());
        assertEquals(Collections.emptyList(), options.getSteps());
    }

    @Test
    void optionsTellWhetherTheRecordIsStillRunning() {
        job.setStatus(BuildStatus.DEPLOYING);

        PipelineRetryOptionsDTO options = service.getRetryOptions(30L);

        assertFalse(options.isRetryable());
        assertTrue(options.isRunning(), "执行中的记录：日志弹窗不显示重跑按钮");
    }

    @Test
    void optionsForNeverRunRecordSayClickRun() {
        job.setStatus(BuildStatus.CREATED);
        stages.clear();

        PipelineRetryOptionsDTO options = service.getRetryOptions(30L);

        assertFalse(options.isRetryable());
        assertFalse(options.isRunning(), "未运行的记录不算执行中");
        assertTrue(options.getBlockedReason().contains("还没有运行过"), options.getBlockedReason());
    }

    @Test
    void savedOutputsBeforeTheResumeStepAreMergedInOrder() {
        stages.get(0).setOutputData("{\"workspace\":\"/a\",\"k\":\"1\"}");
        stages.get(1).setOutputData("{\"k\":\"2\",\"commitId\":\"abc\"}");
        stages.get(2).setStatus("PENDING");

        PipelineRetryService.ResumePoint point = PipelineRetryService.resumePoint(stages);

        assertEquals(Integer.valueOf(3), point.getFromOrder());
        assertEquals("2", point.getOutputs().get("k"), "后面的步骤覆盖前面的同名输出");
        assertEquals("/a", point.getOutputs().get("workspace"));
        assertEquals("abc", point.getOutputs().get("commitId"));
    }
}
