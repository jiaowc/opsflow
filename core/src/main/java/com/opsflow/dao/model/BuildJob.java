package com.opsflow.dao.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * 构建/部署任务数据库实体（build_job 表）。
 * <p>
 * 可由用户手动发起，也可由扩展（如企业版上线任务）按模块自动创建 CD 任务（deployTaskId 非空）。
 * 执行状态参见 {@link com.opsflow.common.constant.BuildStatus}。
 * </p>
 */
@Data
@TableName("build_job")
public class BuildJob {
    
    @TableId(type = IdType.AUTO)
    private Long id;
    
    /** 任务编号，系统生成 */
    private String jobNumber;

    /**
     * 任务显示名称
     */
    private String taskName;
    
    /** 关联服务 ID */
    private Long serviceId;
    
    /** 目标部署环境 ID */
    private Long envId;
    
    /** Git 分支名或镜像 tag（CD 场景下通常为版本号） */
    private String branch;

    /**
     * Git 引用类型。
     * 合法值：branch、tag
     */
    private String gitType;

    /** 下次构建使用的分支/Tag：编辑任务时只写组内最新一行，历史行的 branch 不改。为空表示沿用 branch */
    private String nextBranch;

    /** 下次构建使用的 Git 类型（branch/tag）。为空表示沿用 gitType */
    private String nextGitType;

    private Integer buildNumber;

    /** 镜像 tag */
    private String imageTag;
    
    /** 完整镜像地址 registry/project/service:tag */
    private String imageFullName;
    
    /**
     * 执行状态。
     * 合法值：pending、building、deploying、success、failed 等（见 BuildStatus）
     */
    private String status;

    private String errorMessage;
    
    private Long creatorId;
    
    private LocalDateTime startTime;
    
    private LocalDateTime endTime;
    
    private LocalDateTime createTime;
    
    private LocalDateTime updateTime;
    
    /**
     * 引用的流水线模版 ID
     */
    private Long pipelineTemplateId;
    
    /**
     * 构建/部署参数 JSON，含 imageFullName、servicePort、namespace 等流水线变量
     */
    private String buildParameters;

    /** 本次执行所用构建节点 ID，从中间步骤重新运行时固定用它 */
    private Long buildNodeId;

    /** 在原记录上重新运行的次数 */
    private Integer retryCount;

    /**
     * 关联上线任务 ID；由审批通过后的 CD 流程创建时不为空
     */
    private Long deployTaskId;

    /**
     * 副本数（模版变量 ${replicas}）：流水线任务设置的值，为空表示跟随环境的默认副本数；
     * 上线任务（企业版）创建的记录存本次上线用的值。整组记录一起改（和分组字段一样），新记录从最新一条复制。
     * 清空时用 UpdateWrapper 写 NULL，这里按默认策略跳过 null，局部更新不会把它冲掉
     */
    private Integer replicas;

    /** 这条记录执行时实际用的副本数：第一次执行时写入，在原记录上重新运行时沿用，不再重新取值 */
    private Integer appliedReplicas;

    /**
     * 作废时间：上线任务解锁时，解锁前建出的 CD 模块被作废，不再参与调度、重试和任务状态汇总；
     * 为空表示有效。只有企业版的上线任务会写，普通流水线 Job 一直为空
     */
    private LocalDateTime supersededAt;
}
