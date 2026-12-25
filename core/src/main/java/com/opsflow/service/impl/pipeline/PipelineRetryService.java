package com.opsflow.service.impl.pipeline;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.opsflow.api.dto.BuildResponse;
import com.opsflow.api.dto.PipelineRetryOptionsDTO;
import com.opsflow.api.dto.PipelineStepDTO;
import com.opsflow.common.constant.BuildStatus;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.exception.NotFoundException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.BuildJobStageMapper;
import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.BuildJobStage;
import com.opsflow.dao.model.Env;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.integration.pipeline.StageLogStore;
import com.opsflow.service.PipelineStepResolveService;
import com.opsflow.service.ProjectAccessService;
import com.opsflow.spi.ProdDeployPolicy;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 在原记录上从某一步重新运行流水线（社区版、企业版都有）。
 * <p>记录编号不变：第 N 步之前的阶段保持原样（输出从 {@code output_data} 读回交给后面的步骤），
 * 第 N 步及之后重置为等待，日志接在原日志后面写；记录改回构建中，走原有的排队 / 执行流程。</p>
 * <p>从中间步骤开始依赖构建节点工作目录里上次留下的文件，所以要求：之前的步骤都成功、保存过输出，
 * 同一服务和环境之后没有再运行过，原来的构建节点还在。从第 1 步重新运行不受这些限制。</p>
 */
@Slf4j
@Component
public class PipelineRetryService {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Autowired
    private BuildJobMapper buildJobMapper;

    @Autowired
    private BuildJobStageMapper buildJobStageMapper;

    @Autowired
    private BuildNodeMapper buildNodeMapper;

    @Autowired
    private EnvMapper envMapper;

    @Autowired
    private PipelineMapper pipelineMapper;

    @Autowired
    private PipelineJobSupport support;

    @Autowired
    private PipelineStepResolveService pipelineStepResolveService;

    @Autowired
    private ProdDeployPolicy prodDeployPolicy;

    @Autowired
    private ProjectAccessService projectAccessService;

    @Autowired
    private PipelineNodePreflight pipelineNodePreflight;

    @Autowired
    private PipelineJobRunner runner;

    @Autowired
    private StageLogStore stageLogStore;

    /** 重新运行时从哪一步开始，以及之前各步保存的输出（按步骤顺序合并，后面的覆盖前面的同名项） */
    @Getter
    public static final class ResumePoint {
        private final Integer fromOrder;
        private final Map<String, String> outputs;

        ResumePoint(Integer fromOrder, Map<String, String> outputs) {
            this.fromOrder = fromOrder;
            this.outputs = outputs;
        }
    }

    /**
     * 从阶段记录算出续跑点：第一个不是成功 / 跳过的步骤；它之前各步的输出依次合并。
     * 全部成功时 fromOrder 为空（从头执行）。
     */
    public static ResumePoint resumePoint(List<BuildJobStage> stages) {
        Map<String, String> outputs = new LinkedHashMap<>();
        for (BuildJobStage stage : sorted(stages)) {
            if (!isDone(stage)) {
                return new ResumePoint(stage.getStepOrder(), outputs);
            }
            outputs.putAll(PipelineStepOutputs.parse(stage.getOutputData()));
        }
        return new ResumePoint(null, outputs);
    }

    /**
     * 从第 fromStep 步重新运行这条记录。
     *
     * @param jobId    构建记录 ID
     * @param fromStep 步骤序号（阶段记录的 stepOrder）
     */
    @Transactional
    public BuildResponse retryFromStep(Long jobId, Integer fromStep) {
        BuildJob job = buildJobMapper.selectById(jobId);
        if (job == null) {
            throw new NotFoundException("构建记录不存在");
        }
        support.assertJobEnvAccessible(job);
        // 重新运行同样会部署，要求能操作该服务
        projectAccessService.assertCanOperateService(job.getServiceId());

        Pipeline pipeline = pipelineMapper.selectById(job.getPipelineTemplateId());
        List<BuildJobStage> stages = loadStages(jobId);
        String blocked = recordBlockedReason(job, pipeline, stages);
        if (blocked != null) {
            throw new BusinessException(blocked);
        }
        support.assertNoRunningBuild(job.getServiceId(), job.getEnvId());
        Env env = PipelineJobSupport.requireExistingEnv(
                job.getEnvId() != null ? envMapper.selectById(job.getEnvId()) : null, job.getEnvId());
        prodDeployPolicy.checkDirectDeploy(env, ProdDeployPolicy.Trigger.REBUILD);
        pipelineNodePreflight.assertNodesSelected(pipeline, env, job.getBuildParameters());

        String stepBlocked = stepBlockedReason(job, stages, fromStep, null);
        if (stepBlocked != null) {
            throw new BusinessException(stepBlocked);
        }

        boolean fromFirst = fromStep.equals(sorted(stages).get(0).getStepOrder());
        int attempt = retryCount(job) + 1;
        resetStages(job, stages, fromStep, attempt);
        markRetrying(job, attempt, fromFirst);
        log.info("流水线在原记录上重新运行: jobId={}, jobNumber={}, fromStep={}, 第 {} 次执行",
                jobId, job.getJobNumber(), fromStep, attempt + 1);

        runner.relaunchRetry(jobId);

        BuildResponse response = new BuildResponse();
        response.setJobId(job.getId());
        response.setJobNumber(job.getJobNumber());
        response.setTaskName(job.getTaskName());
        response.setStatus(BuildStatus.BUILDING);
        response.setStartTime(job.getStartTime());
        return response;
    }

    /** 这条记录可以从哪些步骤重新运行，以及不能时的原因（供界面选步骤） */
    public PipelineRetryOptionsDTO getRetryOptions(Long jobId) {
        BuildJob job = buildJobMapper.selectById(jobId);
        if (job == null) {
            throw new NotFoundException("构建记录不存在");
        }
        support.assertJobEnvAccessible(job);

        PipelineRetryOptionsDTO dto = new PipelineRetryOptionsDTO();
        dto.setRetryCount(retryCount(job));
        dto.setRunning(!BuildStatus.FAILED.equals(job.getStatus()) && !BuildStatus.SUCCESS.equals(job.getStatus())
                && !BuildStatus.CREATED.equals(job.getStatus()));
        List<BuildJobStage> stages = loadStages(jobId);
        String blocked = recordBlockedReason(job, pipelineMapper.selectById(job.getPipelineTemplateId()), stages);
        if (blocked != null) {
            dto.setRetryable(false);
            dto.setBlockedReason(blocked);
            return dto;
        }
        dto.setRetryable(true);

        Boolean[] laterRun = new Boolean[1];
        Integer firstRetryable = null;
        Integer firstFailed = null;
        for (BuildJobStage stage : sorted(stages)) {
            PipelineRetryOptionsDTO.StepOption option = new PipelineRetryOptionsDTO.StepOption();
            option.setOrder(stage.getStepOrder());
            option.setStageId(stage.getId());
            option.setName(stage.getStepName() != null ? stage.getStepName() : stage.getStepType());
            option.setStatus(stage.getStatus());
            String reason = stepBlockedReason(job, stages, stage.getStepOrder(), laterRun);
            option.setRetryable(reason == null);
            option.setReason(reason);
            dto.getSteps().add(option);
            if (reason == null && firstRetryable == null) {
                firstRetryable = stage.getStepOrder();
            }
            if (firstFailed == null && "FAILURE".equals(stage.getStatus())) {
                firstFailed = stage.getStepOrder();
            }
        }
        dto.setDefaultStep(firstFailed != null ? firstFailed : firstRetryable);
        return dto;
    }

    /** 整条记录不能在原记录上重新运行的原因；可以时返回 null */
    private String recordBlockedReason(BuildJob job, Pipeline pipeline, List<BuildJobStage> stages) {
        if (job.getDeployTaskId() != null) {
            return "这条记录由上线任务创建，暂不支持从某一步重新运行，请在上线任务里重试";
        }
        if ("true".equalsIgnoreCase(support.parseBuildParamMap(job.getBuildParameters()).get("rollback"))) {
            return "回滚记录不支持从某一步重新运行，需要时请重新发起回滚";
        }
        if (BuildStatus.CREATED.equals(job.getStatus())) {
            return "任务还没有运行过，请点「运行」开始构建";
        }
        if (!BuildStatus.FAILED.equals(job.getStatus()) && !BuildStatus.SUCCESS.equals(job.getStatus())) {
            return "任务正在执行或排队中，结束后才能重新运行";
        }
        try {
            PipelineJobSupport.requireEnabledPipeline(pipeline);
        } catch (BusinessException e) {
            return e.getMessage();
        }
        if (!stepsMatch(pipeline, stages)) {
            return "流水线模版的步骤已修改（步骤数、顺序或类型与这条记录不一致），不能在原记录上重新运行，请点「运行」重新构建";
        }
        return null;
    }

    /** 模版现在的步骤和这条记录的阶段是否一一对应（序号、类型都一样） */
    private boolean stepsMatch(Pipeline pipeline, List<BuildJobStage> stages) {
        List<PipelineStepDTO> steps;
        try {
            steps = pipelineStepResolveService.resolveSteps(support.parseSteps(pipeline.getStepsConfig()));
        } catch (Exception e) {
            log.warn("解析流水线步骤失败: pipelineId={}, {}", pipeline.getId(), e.getMessage());
            return false;
        }
        List<BuildJobStage> ordered = sorted(stages);
        if (steps == null || steps.isEmpty() || steps.size() != ordered.size()) {
            return false;
        }
        for (int i = 0; i < steps.size(); i++) {
            PipelineStepDTO step = steps.get(i);
            BuildJobStage stage = ordered.get(i);
            int order = step.getOrder() != null ? step.getOrder() : i + 1;
            if (stage.getStepOrder() == null || stage.getStepOrder() != order
                    || step.getStepType() == null || !step.getStepType().equals(stage.getStepType())) {
                return false;
            }
        }
        return true;
    }

    /**
     * 不能从第 fromStep 步开始的原因；可以时返回 null。
     *
     * @param laterRunCache 多次调用时缓存「之后又运行过」的查询结果，可为 null
     */
    private String stepBlockedReason(BuildJob job, List<BuildJobStage> stages, Integer fromStep, Boolean[] laterRunCache) {
        List<BuildJobStage> ordered = sorted(stages);
        BuildJobStage target = fromStep == null ? null : ordered.stream()
                .filter(s -> fromStep.equals(s.getStepOrder())).findFirst().orElse(null);
        if (target == null) {
            return "步骤不存在：第 " + fromStep + " 步";
        }
        if (target == ordered.get(0)) {
            return null;
        }
        for (BuildJobStage stage : ordered) {
            if (stage == target) {
                break;
            }
            if (!isDone(stage)) {
                return "第 " + stage.getStepOrder() + " 步「" + stageName(stage) + "」没有成功，只能从这一步或更早的步骤重新运行";
            }
            if ("SUCCESS".equals(stage.getStatus()) && stage.getOutputData() == null) {
                return "这条记录是升级前运行的，没有保存步骤输出，只能从第 1 步重新运行";
            }
        }
        if (hasLaterRun(job, laterRunCache)) {
            return "同一服务和环境之后又运行过，构建节点上的工作目录可能已被覆盖，只能从第 1 步重新运行";
        }
        if (job.getBuildNodeId() != null && buildNodeMapper.selectById(job.getBuildNodeId()) == null) {
            return "原来使用的构建节点已删除，只能从第 1 步重新运行";
        }
        return null;
    }

    private boolean hasLaterRun(BuildJob job, Boolean[] cache) {
        if (cache != null && cache[0] != null) {
            return cache[0];
        }
        Long count = buildJobMapper.selectCount(new QueryWrapper<BuildJob>()
                .eq("service_id", job.getServiceId())
                .eq("env_id", job.getEnvId())
                .gt("id", job.getId()));
        boolean later = count != null && count > 0;
        if (cache != null) {
            cache[0] = later;
        }
        return later;
    }

    /** 第 fromStep 步及之后重置为等待；已有日志的在末尾写一行分隔，本次输出接在后面 */
    private void resetStages(BuildJob job, List<BuildJobStage> stages, Integer fromStep, int attempt) {
        LocalDateTime now = LocalDateTime.now();
        BuildJobStage from = stages.stream().filter(s -> fromStep.equals(s.getStepOrder())).findFirst().orElse(null);
        String separator = "\n==== 第 " + (attempt + 1) + " 次执行（" + operatorName() + " 于 " + now.format(TIME_FORMAT)
                + " 从第 " + fromStep + " 步「" + stageName(from) + "」重新运行）====\n";
        for (BuildJobStage stage : stages) {
            if (stage.getStepOrder() == null || stage.getStepOrder() < fromStep) {
                continue;
            }
            if (stage.getLogPath() != null && stageLogStore.exists(stage.getLogPath())) {
                stageLogStore.append(stage.getLogPath(), separator);
            }
            stage.setStatus("PENDING");
            stage.setErrorMessage(null);
            stage.setStartTime(null);
            stage.setEndTime(null);
            stage.setDurationMs(null);
            stage.setOutputData(null);
            stage.setUpdateTime(now);
        }
        // updateById 会忽略 null，置空要用 UpdateWrapper
        buildJobStageMapper.update(null, new UpdateWrapper<BuildJobStage>()
                .eq("build_job_id", job.getId())
                .ge("step_order", fromStep)
                .set("status", "PENDING")
                .set("error_message", null)
                .set("start_time", null)
                .set("end_time", null)
                .set("duration_ms", null)
                .set("output_data", null)
                .set("update_time", now));
    }

    /**
     * 记录改回构建中：清掉上次的结束时间、错误信息和镜像结果（与第一次运行时一样由本次步骤产生），
     * 开始时间保持第一次的；从第 1 步开始时重新按负载选构建节点。
     */
    private void markRetrying(BuildJob job, int attempt, boolean fromFirst) {
        LocalDateTime now = LocalDateTime.now();
        UpdateWrapper<BuildJob> update = new UpdateWrapper<BuildJob>()
                .eq("id", job.getId())
                .set("status", BuildStatus.BUILDING)
                .set("error_message", null)
                .set("end_time", null)
                .set("image_tag", null)
                .set("image_full_name", null)
                .set("retry_count", attempt)
                .set("update_time", now);
        if (fromFirst) {
            update.set("build_node_id", null);
            job.setBuildNodeId(null);
        }
        buildJobMapper.update(null, update);
        job.setStatus(BuildStatus.BUILDING);
        job.setErrorMessage(null);
        job.setEndTime(null);
        job.setImageTag(null);
        job.setImageFullName(null);
        job.setRetryCount(attempt);
        job.setUpdateTime(now);
    }

    private String operatorName() {
        String name = support.getCurrentUsername();
        return name != null && !name.trim().isEmpty() ? name : "-";
    }

    private List<BuildJobStage> loadStages(Long jobId) {
        return buildJobStageMapper.selectList(new QueryWrapper<BuildJobStage>()
                .eq("build_job_id", jobId)
                .orderByAsc("step_order"));
    }

    private static List<BuildJobStage> sorted(List<BuildJobStage> stages) {
        return stages.stream()
                .sorted(Comparator.comparing(s -> s.getStepOrder() != null ? s.getStepOrder() : 0))
                .collect(Collectors.toList());
    }

    private static boolean isDone(BuildJobStage stage) {
        return "SUCCESS".equals(stage.getStatus()) || "SKIPPED".equals(stage.getStatus());
    }

    private static int retryCount(BuildJob job) {
        return job.getRetryCount() != null ? job.getRetryCount() : 0;
    }

    private static String stageName(BuildJobStage stage) {
        if (stage == null) {
            return "-";
        }
        return stage.getStepName() != null ? stage.getStepName() : stage.getStepType();
    }
}
