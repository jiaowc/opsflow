package com.opsflow.spi;

import java.util.List;

/**
 * 登录页外部登录入口的提供方：核心的 OIDC 身份源、企业版的飞书 / 企业微信 / 钉钉各实现一个。
 * 核心按 {@code GET /api/auth/login-entries} 汇总后由登录页渲染；登录前就会调用，不要返回敏感信息。
 * <p>只返回已开通、已启用且配置完整的入口；没有时返回空列表。</p>
 */
public interface LoginEntryProvider {

    List<LoginEntry> loginEntries();
}
