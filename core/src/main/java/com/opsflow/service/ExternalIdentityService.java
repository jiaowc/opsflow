package com.opsflow.service;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 外部身份（扩展提供的单点登录方式）和本地用户的对应关系，存在 user_external_identity：
 * (provider, subject) 唯一，(user_id, provider) 唯一。
 * <p>provider 由登录方式自己定义（只允许小写字母、数字、横线、下划线和冒号，最长 32），核心不解析；
 * 核心的 OIDC 身份源用 {@code oidc:<标识>}。subject 最长 255。
 * subject 去掉首尾空白后按区分大小写的精确匹配存取；平台 ID 不区分大小写时，由扩展在调用前自行归一化。</p>
 */
public interface ExternalIdentityService {

    /** 按外部用户 ID 找本地用户；没有对应关系返回 null */
    Long findUserId(String provider, String subject);

    /** 某个本地用户在该登录方式下的外部用户 ID；没有返回 null */
    String findSubject(Long userId, String provider);

    /**
     * 一批本地用户在该登录方式下的外部用户 ID（用户列表用，一次查完，不按行查库）：
     * 键为用户 ID，没有对应关系的用户不在结果里；用户列表为空或登录方式为空时返回空表。
     * 默认逐个调 {@link #findSubject}，实现类应改为一次查询。
     */
    default Map<Long, String> findSubjects(String provider, Collection<Long> userIds) {
        Map<Long, String> result = new LinkedHashMap<>();
        if (provider == null || provider.trim().isEmpty() || userIds == null) {
            return result;
        }
        for (Long userId : userIds) {
            String subject = findSubject(userId, provider);
            if (subject != null) {
                result.put(userId, subject);
            }
        }
        return result;
    }

    /**
     * 设置对应关系：subject 为空表示解除；该外部用户 ID 已对应到其他本地用户时抛
     * {@link com.opsflow.common.exception.BusinessException}。
     */
    void bind(Long userId, String provider, String subject);

    /** 某个本地用户绑定了哪些登录方式（provider 列表，按库里顺序、去重）；用户为空返回空列表 */
    List<String> findProviders(Long userId);

    /** 删除用户时清理 */
    void removeAll(Long userId);
}
