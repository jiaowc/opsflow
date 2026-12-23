package com.opsflow.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AccessLevel;
import lombok.Data;
import lombok.Getter;
import lombok.Setter;

/**
 * 构建请求DTO
 */
@Data
public class BuildRequest {
    
    /**
     * 任务名称
     */
    private String taskName;

    /**
     * 服务ID
     */
    private Long serviceId;
    
    /**
     * 环境ID
     */
    private Long envId;
    
    /**
     * Git分支或Tag
     */
    private String branch;

    /**
     * Git 类型：branch / tag
     */
    private String gitType;
    
    /**
     * Pipeline模板ID
     */
    private Long pipelineTemplateId;
    
    /**
     * 构建参数
     */
    private BuildParameters buildParameters;
    
    /**
     * 是否自动部署
     */
    private Boolean autoDeploy;

    /**
     * 保存后是否立即运行。不传按 true（与以前一样创建即构建）；false 时只保存任务，状态为「未运行」，
     * 之后在列表点「运行」才开始构建。
     */
    private Boolean runNow;

    /**
     * 副本数（模版变量 ${replicas}），0 ~ 100；为空表示跟随环境的默认副本数（环境也没设时为 1）。
     * 新建时为空就不设置（不把环境的值拷进来）；编辑时不带这个字段表示不改，传 null 表示改回跟随环境。
     */
    private Integer replicas;

    /** 请求里是否带了 replicas（含显式 null）；不是接口字段 */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private boolean replicasProvided;

    public void setReplicas(Integer replicas) {
        this.replicas = replicas;
        this.replicasProvided = true;
    }

    /** 请求里是否带了 replicas 字段 */
    public boolean replicasProvided() {
        return replicasProvided;
    }
    
    /**
     * 构建参数类
     */
    /**
     * 字段名开头是连续大写（ENV、LIMIT_CPU 等）的，用 {@code @JsonProperty} 固定 JSON 字段名为原来的写法（env、limit_CPU 等）：
     * Jackson 2 由 getter 推出名字时把开头的连续大写都转成小写，Jackson 3（Spring Boot 4 的接口 JSON）改为 JavaBeans 标准规则，
     * 会变成 ENV、LIMIT_CPU。显式写名字后两边一致，接口收发的字段名不变。
     */
    @Data
    public static class BuildParameters {
        /**
         * 环境：dev, auto, uat, prod
         */
        @JsonProperty("env")
        private String ENV;
        
        /**
         * 构建节点ID
         */
        private Long node;
        
        /**
         * 服务名称（对应服务管理）
         */
        private String Service_Name;
        
        /**
         * 代码分支
         */
        private String Branch;
        
        /**
         * 代码地址
         */
        private String Code_Path;
        
        /**
         * Harbor地址URL
         */
        private String Harbor;
        
        /**
         * 服务端口
         */
        private Integer Port;
        
        /**
         * 副本数（旧字段）：请求里没带顶层 replicas 时当作流水线任务的副本数，请改用顶层 replicas
         */
        private Integer Replicas;
        
        /**
         * CPU限制，如：500m
         */
        @JsonProperty("limit_CPU")
        private String LIMIT_CPU;
        
        /**
         * 内存使用限制，如：512Mi
         */
        @JsonProperty("limit_MEM")
        private String LIMIT_MEM;
        
        /**
         * 初始CPU使用分配，如：100m
         */
        @JsonProperty("req_CPU")
        private String REQ_CPU;
        
        /**
         * 初始内存分配，如：128Mi
         */
        @JsonProperty("req_MEM")
        private String REQ_MEM;
    }
}


