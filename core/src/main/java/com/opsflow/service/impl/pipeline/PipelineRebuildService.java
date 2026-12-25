package com.opsflow.service.impl.pipeline;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.api.dto.BuildResponse;
import com.opsflow.common.constant.BuildStatus;
import com.opsflow.common.constant.PipelineTypes;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.exception.NotFoundException;
import com.opsflow.common.util.BuildJobCreatorUtils;
import com.opsflow.common.util.JobNumberGenerator;
import com.opsflow.dao.mapper.*;
import com.opsflow.dao.model.*;
import com.opsflow.service.ProjectAccessService;
import com.opsflow.spi.ProdDeployPolicy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 流水线任务「重新构建」：按任务组最近一次配置新建 BuildJob 并执行。
 * <p>由 {@link com.opsflow.service.impl.PipelineRunServiceImpl} 拆分而来，行为保持不变。</p>
 */
@Slf4j
@Component
public class PipelineRebuildService {
    @Autowired
    private BuildJobMapper buildJobMapper;

    @Autowired
    private EnvMapper envMapper;

    @Autowired
    private ProdDeployPolicy prodDeployPolicy;

    @Autowired
    private ProjectAccessService projectAccessService;

    @Autowired
    private BuildJobLifecycleNotifier lifecycleNotifier;

    @Autowired
    private PipelineJobSupport support;

    @Autowired
    private PipelineJobRunner runner;

    @Autowired
    private PipelineMapper pipelineMapper;

    @Autowired
    private PipelineNodePreflight pipelineNodePreflight;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 流水线视图「重新构建」：在同一任务组（taskName + service + env + pipeline）下新建一次 BuildJob 并执行。
     * <p><b>业务流程</b></p>
     * <ol>
     *   <li>解析 anchor 与组内最新 Job 作为配置来源（分支、模板、构建参数等）；</li>
     *   <li>若组内仍有 BUILDING/DEPLOYING 任务则拒绝；</li>
     *   <li>insert 新 BuildJob（BUILDING + startTime），{@code deployTaskId} 为空（非 CD 路径）；</li>
     *   <li>调用 {@link PipelineJobRunner#launchJob} 初始化阶段并异步执行。</li>
     * </ol>
     * 与上线任务 CD 的区别：不经过上线任务 CD，不会设置 deployTaskId，也不会触发 CD 回写。
     *
     * @param jobId 组内任意一次历史 BuildJob ID（用于定位任务组）
     * @return 新建 BuildJob 的基本信息（jobId、jobNumber、status 等）
     */
    @Transactional
    public BuildResponse rebuildPipelineJob(Long jobId) {
        BuildJob ref = buildJobMapper.selectById(jobId);
        if (ref == null) {
            throw new NotFoundException("流水线任务不存在");
        }
        support.assertJobEnvAccessible(ref);
        // 上线任务创建的 CD Job 重跑同样会部署，也要求能操作该服务
        projectAccessService.assertCanOperateService(ref.getServiceId());
        if (ref.getDeployTaskId() != null) {
            BuildResponse managed = lifecycleNotifier.retryManagedJob(ref);
            if (managed == null) {
                throw new BusinessException("该任务由上线任务创建，当前版本不支持重新执行");
            }
            return managed;
        }
        return startRebuild(ref, support.getCurrentUserId(), support.getCurrentUsername(),
                ProdDeployPolicy.Trigger.REBUILD);
    }

    /**
     * 按任务组最近一次配置新建一次构建；不做登录态/视图权限校验，调用方负责。
     *
     * @param creatorId 为 null 时沿用上次构建的创建人
     */
    private BuildResponse startRebuild(BuildJob ref, Long creatorId, String creatorName,
                                       ProdDeployPolicy.Trigger trigger) {
        BuildJob anchor = support.resolveAnchorJob(ref);
        BuildJob configSource = support.resolveLatestJobInGroup(anchor);

        if (support.isGroupRunning(anchor)) {
            throw new BusinessException("任务正在构建中，请稍后再试");
        }
        support.assertNoRunningBuild(configSource.getServiceId(), configSource.getEnvId());
        // 普通流水线现在可以建在生产环境上，重建时同样要过生产部署策略
        Env env = PipelineJobSupport.requireExistingEnv(
                configSource.getEnvId() != null ? envMapper.selectById(configSource.getEnvId()) : null, configSource.getEnvId());
        prodDeployPolicy.checkDirectDeploy(env, trigger);
        // 模版禁用后已有任务也不能再跑；推送触发时这里抛出的原因会记进 skipped
        Pipeline pipeline = PipelineJobSupport.requireEnabledPipeline(configSource.getPipelineTemplateId() != null
                ? pipelineMapper.selectById(configSource.getPipelineTemplateId()) : null);
        // 点「运行」时模版缺节点直接提示；推送触发照常生成记录，执行时失败并在记录里写明原因
        if (trigger == ProdDeployPolicy.Trigger.REBUILD) {
            pipelineNodePreflight.assertNodesSelected(pipeline, env, configSource.getBuildParameters());
        }

        // 新建时选了「只保存不运行」的任务：在这条「未运行」记录上开始，不再另建一条空记录
        if (BuildStatus.CREATED.equals(configSource.getStatus())) {
            return startCreatedJob(configSource, creatorId, creatorName);
        }

        BuildJob newJob = new BuildJob();
        newJob.setJobNumber(JobNumberGenerator.generateBuildJobNumber());
        newJob.setTaskName(configSource.getTaskName());
        newJob.setServiceId(configSource.getServiceId());
        newJob.setEnvId(configSource.getEnvId());
        newJob.setBranch(support.configuredBranch(configSource));
        newJob.setGitType(support.configuredGitType(configSource));
        newJob.setPipelineTemplateId(configSource.getPipelineTemplateId());
        // 副本数是任务配置，新记录照抄（空仍表示跟随环境）；实际用的值执行时重新取，不沿用上一条记录的
        newJob.setReplicas(configSource.getReplicas());
        // Run 必须跑完整 CI+CD：去掉回滚标记；回滚写入的镜像参数也要去掉（纯 CD 流水线除外）
        newJob.setBuildParameters(copyParamsForFullRebuild(configSource.getBuildParameters(),
                keepImageParams(configSource.getPipelineTemplateId())));
        newJob.setStatus(BuildStatus.BUILDING);
        newJob.setStartTime(LocalDateTime.now());
        BuildJobCreatorUtils.stampCreator(objectMapper, newJob,
                creatorId != null ? creatorId : configSource.getCreatorId(),
                creatorName);
        buildJobMapper.insert(newJob);

        // 同步准备阶段 + 提交后异步执行
        runner.launchJob(newJob.getId());

        BuildResponse response = new BuildResponse();
        response.setJobId(newJob.getId());
        response.setJobNumber(newJob.getJobNumber());
        response.setTaskName(newJob.getTaskName());
        response.setStatus(BuildStatus.BUILDING);
        response.setStartTime(newJob.getStartTime());
        return response;
    }

    /**
     * 第一次运行「未运行」的任务：只有状态仍是 CREATED 时改成 BUILDING（同时点两次只有一次生效），然后照常执行。
     * creatorId 为 null 时沿用创建人；有值时记成这次点「运行」的人。
     * <p>运行前编辑过的分支 / Tag 只记在 nextBranch / nextGitType，执行读的是 branch / gitType，
     * 所以这里按任务当前配置一并写入，和普通重跑新建记录时取值一致。</p>
     */
    private BuildResponse startCreatedJob(BuildJob job, Long creatorId, String creatorName) {
        BuildJob update = new BuildJob();
        update.setBranch(support.configuredBranch(job));
        update.setGitType(support.configuredGitType(job));
        update.setStatus(BuildStatus.BUILDING);
        update.setStartTime(LocalDateTime.now());
        if (creatorId != null || creatorName != null) {
            update.setBuildParameters(job.getBuildParameters());
            BuildJobCreatorUtils.stampCreator(objectMapper, update, creatorId, creatorName);
        }
        int changed = buildJobMapper.update(update, new QueryWrapper<BuildJob>()
                .eq("id", job.getId())
                .eq("status", BuildStatus.CREATED));
        if (changed == 0) {
            throw new BusinessException("任务正在构建中，请稍后再试");
        }
        runner.launchJob(job.getId());

        BuildResponse response = new BuildResponse();
        response.setJobId(job.getId());
        response.setJobNumber(job.getJobNumber());
        response.setTaskName(job.getTaskName());
        response.setStatus(BuildStatus.BUILDING);
        response.setStartTime(update.getStartTime());
        return response;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public BuildResponse rebuildForWebhook(Long anchorJobId, String creatorName) {
        BuildJob anchor = buildJobMapper.selectById(anchorJobId);
        if (anchor == null) {
            throw new BusinessException("流水线任务不存在");
        }
        return startRebuild(anchor, null, creatorName, ProdDeployPolicy.Trigger.WEBHOOK_PUSH);
    }

    /**
     * 纯 CD 流水线没有镜像制作步骤，Run 要沿用当前镜像，所以保留镜像参数；其余类型（含模版已删除）一律去掉。
     */
    private boolean keepImageParams(Long pipelineTemplateId) {
        Pipeline pipeline = pipelineTemplateId != null ? pipelineMapper.selectById(pipelineTemplateId) : null;
        return pipeline != null && PipelineTypes.CD.equals(PipelineTypes.normalize(pipeline.getPipelineType()));
    }

    /**
     * 复制构建参数供「Run」完整重建：去掉回滚标记，避免误跳过 CI。
     * <p>普通记录的构建参数里不会有镜像键，有就是回滚写入（或之后的 Run 一路复制下来）的，
     * 所以不看回滚标记，按 {@code keepImage} 决定是否一并去掉 image / imageFullName / imageTag。</p>
     *
     * @param keepImage true 时保留镜像参数（纯 CD 流水线）
     */
    String copyParamsForFullRebuild(String sourceJson, boolean keepImage) {
        Map<String, String> params = new HashMap<>(support.parseBuildParamMap(sourceJson));
        params.remove("rollback");
        params.remove("rollbackFromJobId");
        params.remove("rollbackFromImage");
        if (!keepImage) {
            params.remove("image");
            params.remove("imageFullName");
            params.remove("imageTag");
        }
        if (params.isEmpty()) {
            return sourceJson == null || sourceJson.trim().isEmpty() ? null : "{}";
        }
        try {
            return objectMapper.writeValueAsString(params);
        } catch (Exception e) {
            // 不能退回原参数：原参数可能带 rollback=true，新记录会以回滚模式执行、跳过 CI
            log.error("序列化重建参数失败，放弃本次重建: {}", e.getMessage(), e);
            throw new IllegalStateException("重建失败：服务端序列化构建参数出错", e);
        }
    }
}
