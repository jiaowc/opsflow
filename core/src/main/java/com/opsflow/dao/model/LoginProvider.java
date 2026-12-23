package com.opsflow.dao.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 外部登录身份源（OIDC，企业版另有 SAML），(type, code) 唯一；具体配置是 config 里的 JSON，密钥字段单独加密 */
@Data
@TableName("login_provider")
public class LoginProvider {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 协议：oidc / saml */
    private String type;

    /** 标识，用于回调地址和外部身份的登录方式（type:code） */
    private String code;

    /** 登录页显示名 */
    private String name;

    /** 1-启用 0-停用 */
    private Integer enabled;

    /** 登录页顺序，越小越靠前 */
    private Integer sortOrder;

    private String config;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
