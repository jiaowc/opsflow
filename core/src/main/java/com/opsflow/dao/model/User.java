package com.opsflow.dao.model;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * 用户实体
 */
@Data
@TableName("user")
public class User {
    
    @TableId(type = IdType.AUTO)
    private Long id;
    
    /**
     * 用户名
     */
    private String username;
    
    /**
     * 密码（加密）
     */
    private String password;
    
    /**
     * 真实姓名
     */
    private String realName;
    
    /**
     * 邮箱
     */
    private String email;
    
    /**
     * 手机号
     */
    private String phone;
    
    /**
     * 状态：1-启用 0-禁用
     */
    private Integer status;

    /**
     * 来源：local-本地 feishu-飞书 ldap-LDAP radius-RADIUS
     */
    private String source;

    /**
     * 凭证版本号：改密码、重置两步验证等操作时加 1，登录时记进会话，不一致的会话作废。
     * 只能用 SessionAccountChecker 原子加 1，updateById 不写这一列（避免把读到的旧值写回去）。
     */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Integer credentialVersion;
    
    private LocalDateTime createTime;
    
    private LocalDateTime updateTime;
}


