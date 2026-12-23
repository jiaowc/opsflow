package com.opsflow.service.impl.pipeline;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.api.dto.BuildResponse;
import com.opsflow.api.dto.RollbackRequest;
import com.opsflow.common.constant.BuildStatus;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.Env;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.spi.ProdDeployPolicy;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 回滚新建一条构建记录，原记录（镜像、分支、状态、日志）保持不变 */
class PipelineRollbackServiceTest {

    private static final String IMAGE_A = "reg.example.com/ee-dev/opsflow:20261201235824";
    private static final String IMAGE_B = "reg.example.com/ee-dev/opsflow:20261202000242";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private PipelineRollbackService service;
    private BuildJobMapper buildJobMapper;
    private PipelineJobRunner runner;
    private BuildJobLifecycleNotifier notifier;
    private BuildJob latest;
    private BuildJob source;

    @BeforeEach
    void setUp() {
        service = MockInjector.inject(new PipelineRollbackService());
        buildJobMapper = MockInjector.field(service, "buildJobMapper");
        runner = MockInjector.field(service, "runner");
        notifier = MockInjector.field(service, "lifecycleNotifier");
        PipelineMapper pipelineMapper = MockInjector.field(service, "pipelineMapper");
        EnvMapper envMapper = MockInjector.field(service, "envMapper");

        latest = job(31L, "BUILD-031", IMAGE_B, "20261202000242");
        latest.setBranch("dev-ee");
        latest.setGitType("branch");
        latest.setBuildParameters("{\"imageFullName\":\"" + IMAGE_B + "\",\"creatorUsername\":\"bob\",\"k8sNamespace\":\"ee-dev\"}");
        source = job(29L, "BUILD-029", IMAGE_A, "20261201235824");
        source.setBuildParameters("{\"imageFullName\":\"" + IMAGE_A + "\"}");
        when(buildJobMapper.selectById(31L)).thenReturn(latest);
        when(buildJobMapper.selectById(29L)).thenReturn(source);
        when(buildJobMapper.selectList(any())).thenReturn(Arrays.asList(latest, source));
        doAnswer(inv -> {
            ((BuildJob) inv.getArgument(0)).setId(40L);
            return 1;
        }).when(buildJobMapper).insert(any(BuildJob.class));

        Pipeline pipeline = new Pipeline();
        pipeline.setId(3L);
        pipeline.setStatus(1);
        pipeline.setPipelineType("ci_cd");
        when(pipelineMapper.selectById(3L)).thenReturn(pipeline);
        Env env = new Env();
        env.setId(1L);
        env.setName("dev");
        env.setEnvType("nonprod");
        when(envMapper.selectById(1L)).thenReturn(env);

        PipelineJobSupport support = spy(MockInjector.inject(new PipelineJobSupport()));
        doReturn(latest).when(support).resolveAnchorJob(any());
        doReturn(latest).when(support).resolveLatestJobInGroup(any());
        doReturn(false).when(support).isGroupRunning(any());
        doNothing().when(support).assertJobEnvAccessible(any());
        doNothing().when(support).assertNoRunningBuild(any(), any());
        doReturn(7L).when(support).getCurrentUserId();
        doReturn("alice").when(support).getCurrentUsername();
        ReflectionTestUtils.setField(service, "support", support);
        // 历史镜像查询用真实实现（与本服务共用同一个 mapper 桩），保证取数规则没变
        RollbackHistoryQuery history = new RollbackHistoryQuery();
        ReflectionTestUtils.setField(history, "buildJobMapper", buildJobMapper);
        ReflectionTestUtils.setField(history, "support", support);
        ReflectionTestUtils.setField(service, "rollbackHistoryQuery", history);
    }

    private static BuildJob job(Long id, String number, String image, String tag) {
        BuildJob j = new BuildJob();
        j.setId(id);
        j.setJobNumber(number);
        j.setTaskName("opsflow");
        j.setServiceId(3L);
        j.setEnvId(1L);
        j.setPipelineTemplateId(3L);
        j.setStatus(BuildStatus.SUCCESS);
        j.setImageFullName(image);
        j.setImageTag(tag);
        j.setBranch("dev-ee");
        j.setGitType("branch");
        return j;
    }

    private static RollbackRequest rollbackTo(Long sourceJobId) {
        RollbackRequest r = new RollbackRequest();
        r.setSourceJobId(sourceJobId);
        return r;
    }

    private Map<String, String> params(BuildJob job) throws Exception {
        return objectMapper.readValue(job.getBuildParameters(), new TypeReference<Map<String, String>>() {});
    }

    @Test
    void rollbackInsertsNewJobAndKeepsOriginalUntouched() throws Exception {
        BuildResponse response = service.rollbackPipelineJob(31L, rollbackTo(29L));

        verify(buildJobMapper, never()).updateById(any(BuildJob.class));
        ArgumentCaptor<BuildJob> captor = ArgumentCaptor.forClass(BuildJob.class);
        verify(buildJobMapper).insert(captor.capture());
        BuildJob created = captor.getValue();

        assertNotEquals("BUILD-031", created.getJobNumber(), "新记录有自己的编号");
        assertEquals("opsflow", created.getTaskName());
        assertEquals(Long.valueOf(3L), created.getServiceId());
        assertEquals(Long.valueOf(1L), created.getEnvId());
        assertEquals(Long.valueOf(3L), created.getPipelineTemplateId());
        assertNull(created.getDeployTaskId());
        assertEquals(IMAGE_A, created.getImageFullName());
        assertEquals("20261201235824", created.getImageTag());
        assertEquals("dev-ee", created.getBranch(), "分支照抄原 Job，不能写成镜像 tag");
        assertEquals("branch", created.getGitType());
        assertEquals(BuildStatus.PENDING, created.getStatus());
        assertEquals(Long.valueOf(7L), created.getCreatorId());

        Map<String, String> p = params(created);
        assertEquals("true", p.get("rollback"));
        assertEquals("29", p.get("rollbackFromJobId"));
        assertEquals(IMAGE_B, p.get("rollbackFromImage"));
        assertEquals(IMAGE_A, p.get("image"));
        assertEquals("ee-dev", p.get("k8sNamespace"));
        assertEquals("alice", p.get("creatorUsername"), "记录执行回滚的人");

        // 原记录一个字段都不动
        assertEquals(IMAGE_B, latest.getImageFullName());
        assertEquals("20261202000242", latest.getImageTag());
        assertEquals("dev-ee", latest.getBranch());
        assertEquals(BuildStatus.SUCCESS, latest.getStatus());
        assertEquals("bob", params(latest).get("creatorUsername"));

        verify(notifier).rollbackStarted(created);
        verify(runner).launchJob(40L);
        assertEquals(Long.valueOf(40L), response.getJobId());
        assertEquals(created.getJobNumber(), response.getJobNumber());
    }

    @Test
    void rollbackKeepsPendingBranchEdit() {
        latest.setNextBranch("release/1.2");
        latest.setNextGitType("branch");
        service.rollbackPipelineJob(31L, rollbackTo(29L));
        ArgumentCaptor<BuildJob> captor = ArgumentCaptor.forClass(BuildJob.class);
        verify(buildJobMapper).insert(captor.capture());
        assertEquals("dev-ee", captor.getValue().getBranch());
        assertEquals("release/1.2", captor.getValue().getNextBranch(), "编辑过、还没生效的分支要带到新记录上");
        assertEquals("branch", captor.getValue().getNextGitType());
    }

    @Test
    void rollbackKeepsTheTaskReplicasButNotTheAppliedValue() {
        latest.setReplicas(4);
        latest.setAppliedReplicas(4);
        service.rollbackPipelineJob(31L, rollbackTo(29L));
        ArgumentCaptor<BuildJob> captor = ArgumentCaptor.forClass(BuildJob.class);
        verify(buildJobMapper).insert(captor.capture());
        assertEquals(Integer.valueOf(4), captor.getValue().getReplicas(), "任务的副本数配置带到回滚记录上");
        assertNull(captor.getValue().getAppliedReplicas(), "回滚记录执行时自己确定实际用的值");
    }

    /** 上线任务建的 Job 也按生产部署策略判断能否回滚；回滚记录不挂到上线任务上，只在参数里记下来源 */
    @Test
    void managedJobRollsBackThroughPolicyWithoutJoiningTheManagedTask() throws Exception {
        latest.setDeployTaskId(5L);
        latest.setBuildParameters("{\"imageFullName\":\"" + IMAGE_B + "\",\"deployTaskId\":5,\"deploySequence\":2,"
                + "\"k8sNamespace\":\"ee-dev\"}");

        service.rollbackPipelineJob(31L, rollbackTo(29L));

        ArgumentCaptor<BuildJob> captor = ArgumentCaptor.forClass(BuildJob.class);
        verify(buildJobMapper).insert(captor.capture());
        BuildJob created = captor.getValue();
        assertNull(created.getDeployTaskId(), "回滚记录不带 deployTaskId，不参与上线任务的汇总");
        Map<String, String> p = params(created);
        assertFalse(p.containsKey("deployTaskId"), "参数里不能留着原上线任务的 deployTaskId");
        assertFalse(p.containsKey("deploySequence"));
        assertEquals("5", p.get("rollbackOfManagedTaskId"));
        assertEquals("true", p.get("rollback"));
        assertEquals(IMAGE_A, p.get("image"));
        verify(runner).launchJob(40L);
    }

    @Test
    void managedJobRollbackIsStillCheckedByProdDeployPolicy() {
        latest.setDeployTaskId(5L);
        rejectingRollbackPolicy();
        BusinessException list = assertThrows(BusinessException.class, () -> service.listRollbackCandidates(31L));
        BusinessException post = assertThrows(BusinessException.class,
                () -> service.rollbackPipelineJob(31L, rollbackTo(29L)));
        assertEquals("策略拒绝回滚", list.getMessage(), "打开弹窗和提交给出同一个原因");
        assertEquals("策略拒绝回滚", post.getMessage());
        verify(buildJobMapper, never()).insert(any(BuildJob.class));
    }

    /** 回滚参数序列化失败是服务端故障：抛 IllegalStateException（500），不是 BusinessException（400），也不写记录 */
    @Test
    void rollbackParamsSerializeFailureIsServerError() throws Exception {
        ObjectMapper failing = org.mockito.Mockito.spy(new ObjectMapper());
        doThrow(new com.fasterxml.jackson.core.JsonProcessingException("boom") { })
                .when(failing).writeValueAsString(any());
        ReflectionTestUtils.setField(service, "objectMapper", failing);

        assertThrows(IllegalStateException.class, () -> service.rollbackPipelineJob(31L, rollbackTo(29L)));
        verify(buildJobMapper, never()).insert(any(BuildJob.class));
        verify(runner, never()).launchJob(any());
    }

    @Test
    void managedJobIsRollbackableLikeOtherJobs() {
        latest.setDeployTaskId(5L);
        assertTrue(service.canRollback(latest), "能不能点由权限和生产部署策略决定，不再一律置灰");
    }

    /** 生产环境回滚要先经过生产部署策略（企业版强制模式下没有生产部署权限的人被拒），且在二次确认之前 */
    private ProdDeployPolicy rejectingRollbackPolicy() {
        Env prod = new Env();
        prod.setId(1L);
        prod.setName("prod");
        prod.setEnvType("prod");
        EnvMapper envMapper = MockInjector.field(service, "envMapper");
        when(envMapper.selectById(1L)).thenReturn(prod);
        ProdDeployPolicy policy = mock(ProdDeployPolicy.class);
        doThrow(new BusinessException("策略拒绝回滚")).when(policy)
                .checkDirectDeploy(eq(prod), eq(ProdDeployPolicy.Trigger.valueOf("ROLLBACK")));
        ReflectionTestUtils.setField(service, "prodDeployPolicy", policy);
        return policy;
    }

    @Test
    void prodRollbackIsCheckedByProdDeployPolicyBeforeConfirm() {
        rejectingRollbackPolicy();
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.rollbackPipelineJob(31L, rollbackTo(29L)));
        assertEquals("策略拒绝回滚", e.getMessage(), "先按策略拒绝，不让用户先确认再被拒");
        verify(buildJobMapper, never()).insert(any(BuildJob.class));
        verify(runner, never()).launchJob(any());
    }

    @Test
    void rollbackCandidatesShowThePolicyReason() {
        rejectingRollbackPolicy();
        BusinessException e = assertThrows(BusinessException.class, () -> service.listRollbackCandidates(31L));
        assertEquals("策略拒绝回滚", e.getMessage(), "打开回滚弹窗就显示原因");
    }

    @Test
    void rollbackIsRejectedWhenTheEnvWasDeleted() {
        EnvMapper envMapper = MockInjector.field(service, "envMapper");
        when(envMapper.selectById(1L)).thenReturn(null);

        BusinessException listError = assertThrows(BusinessException.class, () -> service.listRollbackCandidates(31L));
        BusinessException rollbackError = assertThrows(BusinessException.class,
                () -> service.rollbackPipelineJob(31L, rollbackTo(29L)));

        assertTrue(listError.getMessage().contains("已被删除"), listError.getMessage());
        assertTrue(rollbackError.getMessage().contains("已被删除"), rollbackError.getMessage());
        verify(buildJobMapper, never()).insert(any(BuildJob.class));
    }
}
