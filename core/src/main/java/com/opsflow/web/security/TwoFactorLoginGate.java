package com.opsflow.web.security;

import com.opsflow.dao.model.User;
import com.opsflow.service.PermissionService;
import com.opsflow.service.TwoFactorService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

/**
 * 身份已确认（密码、LDAP 或单点登录）之后的统一出口：按两步验证策略决定是进入第二步（输入动态码），
 * 还是直接绑定会话；全员强制且未绑定验证器时，登录后要求先绑定。
 * <p>本地登录（{@code AuthController}）和扩展提供的单点登录共用，保证不管从哪个入口登录，两步验证的要求都一样。</p>
 */
@Component
public class TwoFactorLoginGate {

    /** 会话里的「弱口令必须先改密」标记 */
    public static final String MUST_CHANGE_PASSWORD = "mustChangePassword";

    public enum Outcome {
        /** 还差动态码：会话里只有待验证状态，没有登录身份 */
        NEED_CODE,
        /** 已登录（会话里可能带 {@link TwoFactorSession#MUST_ENROLL}） */
        LOGGED_IN
    }

    @Autowired
    private TwoFactorService twoFactorService;

    @Autowired
    private LoginSessionBinder loginSessionBinder;

    @Autowired
    private PermissionService permissionService;

    /**
     * @param mustChangePassword 第一步算出的「弱口令必须改密」，第二步通过后带进会话
     * @param now                写入待验证状态的时间（毫秒），第二步按它算超时
     */
    public Outcome start(HttpServletRequest request, User user, boolean mustChangePassword, long now) {
        TwoFactorService.Policy policy = twoFactorService.policy();
        boolean eligible = policy != TwoFactorService.Policy.OFF && twoFactorService.isEligible(user);
        if (eligible && twoFactorService.isEnrolled(user.getId())) {
            HttpSession session = freshSession(request);
            session.setAttribute(TwoFactorSession.PENDING_USER_ID, user.getId());
            session.setAttribute(TwoFactorSession.PENDING_USERNAME, user.getUsername());
            session.setAttribute(TwoFactorSession.PENDING_AT, now);
            session.setAttribute(TwoFactorSession.PENDING_ATTEMPTS, 0);
            session.setAttribute(TwoFactorSession.PENDING_MUST_CHANGE_PASSWORD, mustChangePassword);
            return Outcome.NEED_CODE;
        }
        login(request, user, mustChangePassword, eligible && policy == TwoFactorService.Policy.REQUIRED);
        return Outcome.LOGGED_IN;
    }

    /** 换会话 ID 后绑定登录身份（第二步通过后也走这里） */
    public HttpSession login(HttpServletRequest request, User user, boolean mustChangePassword, boolean mustEnroll) {
        HttpSession session = request.getSession(true);
        // 认证成功后更换 session ID，防止会话固定攻击
        request.changeSessionId();
        loginSessionBinder.bind(session, user.getUsername(), user.getId(),
                permissionService.listRoleCodesByUserId(user.getId()),
                permissionService.listPermissionCodesByUserId(user.getId()));
        if (mustChangePassword) {
            session.setAttribute(MUST_CHANGE_PASSWORD, Boolean.TRUE);
        }
        if (mustEnroll) {
            session.setAttribute(TwoFactorSession.MUST_ENROLL, Boolean.TRUE);
        }
        return session;
    }

    /** 进入第二步前换一个全新的 session：丢掉旧会话里可能残留的登录身份，也防会话固定 */
    private static HttpSession freshSession(HttpServletRequest request) {
        HttpSession old = request.getSession(false);
        if (old != null) {
            old.invalidate();
        }
        return request.getSession(true);
    }
}
