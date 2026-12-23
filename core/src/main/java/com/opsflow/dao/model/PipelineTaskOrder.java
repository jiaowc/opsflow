package com.opsflow.dao.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 工作视图流水线任务的手动排序（每人一份）。没有记录的任务排在最上面，按创建时间倒序。
 */
@Data
@TableName("pipeline_task_order")
public class PipelineTaskOrder {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 流水线任务（任务组首条 build_job）ID */
    private Long anchorJobId;

    /** 越小越靠前 */
    private Integer sortOrder;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
