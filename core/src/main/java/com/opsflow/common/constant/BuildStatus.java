package com.opsflow.common.constant;

/**
 * 构建状态常量
 */
public class BuildStatus {

    /** 已创建、还没运行过（新建流水线任务时没勾「保存后立即运行」）；点「运行」后在这条记录上开始构建 */
    public static final String CREATED = "CREATED";
    
    public static final String PENDING = "PENDING";
    
    public static final String BUILDING = "BUILDING";
    
    public static final String DEPLOYING = "DEPLOYING";
    
    public static final String SUCCESS = "SUCCESS";
    
    public static final String FAILED = "FAILED";
}



