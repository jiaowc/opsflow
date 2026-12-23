package com.opsflow.service;

import com.opsflow.api.dto.BuildResponse;
import com.opsflow.api.dto.PipelineJobPageResult;
import com.opsflow.api.dto.PipelineJobViewDTO;
import com.opsflow.api.dto.PipelineRetryOptionsDTO;
import com.opsflow.api.dto.PipelineStageDTO;
import com.opsflow.api.dto.PipelineViewDTO;
import com.opsflow.api.dto.BuildRequest;
import com.opsflow.api.dto.RollbackCandidateDTO;
import com.opsflow.api.dto.RollbackRequest;

import java.util.List;
import java.util.Map;

/**
 * 平台原生流水线运行服务
 */
public interface PipelineRunService {

    /**
     * 异步执行构建任务的 Pipeline
     */
    void executeBuildJobAsync(Long buildJobId);

    /**
     * 唯一可靠的 job 启动入口：同步准备 BUILDING + 阶段记录，事务提交后派发执行线程。
     * <p>普通构建、CD 首次启动、CD 重试、CD 串行推进均应调用此方法。</p>
     */
    void launchJob(Long buildJobId);

    /**
     * 同步准备运行：立即标记 BUILDING 并创建 PENDING 阶段，便于前端即时展示；
     * 然后异步真正执行 Pipeline。
     * @deprecated 请使用 {@link #launchJob(Long)}
     */
    void prepareAndExecuteAsync(Long buildJobId);

    /**
     * 查询流水线任务列表（兼容旧接口，默认第一页）
     */
    List<PipelineJobViewDTO> listPipelineJobs(Long envId);

    /**
     * 分页查询流水线任务历史
     */
    PipelineJobPageResult listPipelineJobsPage(Long envId, Long projectId, int page, int pageSize);

    /**
     * 分页查询流水线任务历史（支持关键词搜索）。
     */
    PipelineJobPageResult listPipelineJobsPage(Long envId, Long projectId, String keyword, int page, int pageSize);

    /**
     * 查询构建任务阶段
     */
    List<PipelineStageDTO> getBuildStages(Long buildJobId);

    /**
     * 同一服务 + 环境同时只允许一个任务在运行，有则抛出 BusinessException。
     * 必须在创建任务的同一事务中调用：会锁住服务行直到事务提交，保证并发提交时串行判断。
     */
    void assertNoRunningBuild(Long serviceId, Long envId);

    /**
     * 锁住服务行后查询该服务在此环境运行中的任务（与 {@link #assertNoRunningBuild} 同一把锁），不抛异常。
     *
     * @param excludeJobId 不计入的任务（通常是待启动的任务自身）
     * @return 运行中任务的编号；空闲时返回 null
     */
    String findRunningJobNumber(Long serviceId, Long envId, Long excludeJobId);

    /**
     * 查询阶段日志
     */
    String getStageLog(Long buildJobId, Long stageId);

    /**
     * 查询阶段日志详情（文件增量读取，供前端实时轮询）
     *
     * @param offset 字节偏移，从 0 开始；文件被重写变短时会返回 reset=true
     */
    Map<String, Object> getStageLogDetail(Long buildJobId, Long stageId, long offset);

    /**
     * 查询构建状态（含阶段）
     */
    Map<String, Object> getBuildRunStatus(Long buildJobId);

    /**
     * 查询单个流水线任务详情
     */
    PipelineJobViewDTO getPipelineJob(Long buildJobId);

    /**
     * 更新流水线任务（运行中不可编辑）
     */
    PipelineJobViewDTO updatePipelineJob(Long buildJobId, BuildRequest request);

    /**
     * 删除流水线任务（运行中不可删除）
     */
    boolean deletePipelineJob(Long buildJobId);

    /**
     * 阶段视图：同一任务配置下的历史构建（含各阶段）
     */
    PipelineViewDTO getStageView(Long anchorJobId, int page, int pageSize);

    /**
     * 阶段视图，并把 focusJobId 那次构建标为「当前」（深链）；页码 &lt;= 0 时翻到它所在的页。
     * focusJobId 为空或不属于这个任务时与 {@link #getStageView(Long, int, int)} 相同。
     */
    PipelineViewDTO getStageView(Long anchorJobId, int page, int pageSize, Long focusJobId);

    /**
     * 对已有任务触发一次新构建（不新增任务行）
     */
    BuildResponse rebuildPipelineJob(Long jobId);

    /**
     * 在原记录上从第 fromStep 步重新运行（记录编号不变，之前的步骤沿用上次结果）
     */
    BuildResponse retryFromStep(Long jobId, Integer fromStep);

    /**
     * 这条记录可以从哪些步骤重新运行，以及不能时的原因
     */
    PipelineRetryOptionsDTO getRetryOptions(Long jobId);

    /**
     * 校验当前用户可查看该构建记录（环境视图 + 项目成员）
     */
    void assertJobAccessible(Long jobId);

    /**
     * 流水线任务所在环境是否为生产环境
     */
    boolean isProdEnvJob(Long jobId);

    /**
     * 设置流水线任务是否在代码推送时自动构建
     */
    void setWebhookEnabled(Long jobId, boolean enabled);

    /**
     * 工作视图里拖动调整流水线任务顺序（只影响当前用户）：把任务 sourceId 移到 targetId 的位置。
     * 两个参数都是任务的锚点构建 ID（列表行的 id）。
     */
    void moveTaskOrder(Long sourceId, Long targetId);

    /**
     * 处理 Git 分支推送：触发所有开启了自动构建、仓库与分支均匹配的非生产环境流水线任务。
     *
     * @param repoKeys 推送仓库的归一化路径集合（见 {@link com.opsflow.common.util.GitRepoKey}）
     * @return triggered / skipped 明细
     */
    java.util.Map<String, Object> triggerByGitPush(java.util.Set<String> repoKeys, String branch, String pusher);

    /**
     * 推送触发的单次重新构建（独立事务，保证「运行中校验 + 新建记录」在同一把服务行锁内完成）
     */
    BuildResponse rebuildForWebhook(Long anchorJobId, String creatorName);

    /**
     * 查询可回滚的历史成功版本（同服务、同环境，含镜像地址）
     */
    List<RollbackCandidateDTO> listRollbackCandidates(Long jobId);

    /**
     * 回滚：新建一条回滚记录部署所选历史镜像，仅跑 CD 步骤（原 Job 不变）；上线任务创建的 Job 不能在这里回滚
     */
    BuildResponse rollbackPipelineJob(Long jobId, RollbackRequest request);

    /**
     * 服务启动时回收因重启中断的运行中任务，避免流水线按钮长期禁用。
     */
    void recoverInterruptedRunningJobs();
}
