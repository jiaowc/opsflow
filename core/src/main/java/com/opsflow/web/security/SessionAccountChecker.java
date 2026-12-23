package com.opsflow.web.security;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.model.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.http.HttpSession;

/**
 * 已登录会话是否仍然有效：账号存在、启用，且凭证版本号和登录时一致。
 * <p>改密码、管理员重置密码、重置或解绑两步验证、更换验证器时调用 {@link #revokeOtherSessions}，
 * 给账号的凭证版本号加 1；之后这个账号的其他会话在下一次请求时被作废，发起操作的当前会话保持登录。</p>
 * <p>鉴权拦截器和不经过拦截器的 {@code /api/auth/user} 都用这里的判断。</p>
 */
@Component
public class SessionAccountChecker {

    /** 会话属性：登录时账号的凭证版本号 */
    public static final String ATTR_CREDENTIAL_VERSION = "credentialVersion";

    public enum Status {
        /** 会话有效 */
        OK,
        /** 账号已被禁用或删除 */
        UNUSABLE,
        /** 登录之后改过密码或两步验证，这个会话要重新登录 */
        REVOKED
    }

    @Autowired
    private UserMapper userMapper;

    /** 每次请求按主键查一次用户（开销可忽略），保证禁用、删除、改密对已登录会话即时生效 */
    public Status check(HttpSession session) {
        Object userId = session.getAttribute("userId");
        if (!(userId instanceof Long)) {
            return Status.UNUSABLE;
        }
        User user = userMapper.selectById((Long) userId);
        if (user == null || (user.getStatus() != null && user.getStatus() != 1)) {
            return Status.UNUSABLE;
        }
        return versionOf(user) == sessionVersion(session) ? Status.OK : Status.REVOKED;
    }

    /** 登录成功后记下账号当前的凭证版本号 */
    public void remember(HttpSession session, Long userId) {
        User user = userId != null ? userMapper.selectById(userId) : null;
        session.setAttribute(ATTR_CREDENTIAL_VERSION, versionOf(user));
    }

    /**
     * 作废这个账号的其他会话；keep 不为空且属于该账号时保持登录（本人改密码、解绑验证器的当前会话）。
     */
    public void revokeOtherSessions(Long userId, HttpSession keep) {
        if (userId == null) {
            return;
        }
        userMapper.update(null, new UpdateWrapper<User>().eq("id", userId)
                .setSql("credential_version = credential_version + 1"));
        if (keep != null && userId.equals(keep.getAttribute("userId"))) {
            remember(keep, userId);
        }
    }

    /** 同上，当前请求的会话属于该账号时保持登录（管理员在用户管理里改自己的密码时不被踢出） */
    public void revokeOtherSessions(Long userId) {
        revokeOtherSessions(userId, currentSession());
    }

    private static int versionOf(User user) {
        return user != null && user.getCredentialVersion() != null ? user.getCredentialVersion() : 0;
    }

    /** 升级前登录的会话没有这个属性，按 0 处理：账号的版本号从未变过就照常可用 */
    private static int sessionVersion(HttpSession session) {
        Object v = session.getAttribute(ATTR_CREDENTIAL_VERSION);
        return v instanceof Integer ? (Integer) v : 0;
    }

    private static HttpSession currentSession() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (!(attrs instanceof ServletRequestAttributes)) {
            return null;
        }
        return ((ServletRequestAttributes) attrs).getRequest().getSession(false);
    }
}
