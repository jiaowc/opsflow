package com.opsflow.web.security;

import com.opsflow.dao.model.User;
import com.opsflow.service.account.ExternalProfile;

/**
 * 外部登录时同步已对应账号的资料：{@link #appliesTo} 为 false 时不取外部资料（省一次接口调用），也不同步。
 */
public interface ExternalProfileSync {

    /** 这个账号要不要按外部资料同步（如只同步来源与登录方式一致的账号） */
    boolean appliesTo(User user);

    void sync(User user, ExternalProfile profile);
}
