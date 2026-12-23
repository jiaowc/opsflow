package com.opsflow.web.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.opsflow.common.util.PasswordHasher;
import com.opsflow.common.util.PasswordPolicy;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.model.User;
import com.opsflow.integration.ldap.LdapLoginService;
import com.opsflow.integration.oidc.OidcLoginService;
import com.opsflow.integration.radius.RadiusLoginService;
import com.opsflow.web.audit.AuditLogInterceptor;
import com.opsflow.service.TwoFactorService;
import com.opsflow.web.security.LoginAttemptGuard;
import com.opsflow.web.security.SessionAccountChecker;
import com.opsflow.web.security.SessionPermissionResolver;
import com.opsflow.web.security.TwoFactorLoginGate;
import com.opsflow.web.security.TwoFactorSession;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 认证控制器（本地 / LDAP 登录；第三方登录由扩展提供）。
 * <p>两步验证只拦在这里：密码（或 LDAP）验证通过后，按策略要求动态码（{@code step: two_factor}，第二步走
 * {@code POST /api/auth/two-factor/verify}），或登录后强制绑定。扩展的单点登录直接调用
 * {@link LoginSessionBinder}，不要求动态码。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    /** session 标记：本地用户使用弱口令登录，必须先改密（AuthInterceptor 据此拦截其他 API） */
    public static final String MUST_CHANGE_PASSWORD_KEY = TwoFactorLoginGate.MUST_CHANGE_PASSWORD;

    /** session 计数：修改密码时旧密码连续输错的次数，达到上限作废会话 */
    static final String CHANGE_PASSWORD_FAILURES_KEY = "changePasswordFailures";
    static final int MAX_CHANGE_PASSWORD_FAILURES = 5;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private LdapLoginService ldapLoginService;

    /** RADIUS 登录（社区版）；单元测试里可以不装配 */
    @Autowired(required = false)
    private RadiusLoginService radiusLoginService;

    @Autowired
    private LoginAttemptGuard loginAttemptGuard;

    @Autowired
    private SessionPermissionResolver sessionPermissionResolver;

    @Autowired
    private TwoFactorLoginGate twoFactorLoginGate;

    @Autowired
    private TwoFactorService twoFactorService;

    @Autowired
    private SessionAccountChecker sessionAccountChecker;

    /** 退出时取 OIDC 的 RP 登出地址；只装配了部分组件的测试上下文里可能没有 */
    @Autowired(required = false)
    private OidcLoginService oidcLoginService;

    /** 测试里替换成固定时间 */
    private java.util.function.LongSupplier clock = System::currentTimeMillis;

    /**
     * 登录：校验 user 表密码（BCrypt，兼容历史 MD5 并在登录成功后自动升级）。
     */
    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody Map<String, String> loginRequest, HttpServletRequest request) {
        String username = loginRequest.get("username");
        String password = loginRequest.get("password");

        Map<String, Object> result = new HashMap<>();

        if (!StringUtils.hasText(username) || !StringUtils.hasText(password)) {
            result.put("success", false);
            result.put("message", "用户名和密码不能为空");
            return result;
        }

        String trimmedUsername = username.trim();
        long lockedSeconds = loginAttemptGuard.lockedSeconds(trimmedUsername);
        if (lockedSeconds > 0) {
            return withCode(lockedResult(lockedSeconds), LOGIN_CODE_LOCKED);
        }

        User user = userMapper.selectOne(
                new QueryWrapper<User>().eq("username", trimmedUsername).last("LIMIT 1"));
        // 库按 utf8mb4_unicode_ci 比较，「ädmin」「ａｄｍｉｎ」也会查到 admin：查到用户后按库里的用户名计数，
        // 否则每个变体各有一份失败次数，可以绕过锁定
        String lockKey = lockKey(trimmedUsername, user);
        if (!lockKey.equals(trimmedUsername)) {
            lockedSeconds = loginAttemptGuard.lockedSeconds(lockKey);
            if (lockedSeconds > 0) {
                return withCode(lockedResult(lockedSeconds), LOGIN_CODE_LOCKED);
            }
        }

        // 本地已有非 ldap 来源的同名账号只验本地密码；来源为 ldap、或本地没有且已启用 LDAP 时走 LDAP。
        // RADIUS 同理（来源 radius，或本地没有且已启用）；两者都启用时先 LDAP，LDAP 判定没有这个人才试 RADIUS
        boolean viaLdap = ldapLoginService.shouldUseLdap(user);
        boolean viaRadius = !viaLdap && radiusLoginService != null && radiusLoginService.shouldUseRadius(user);
        if (viaLdap) {
            LdapLoginService.Outcome outcome = ldapLoginService.login(trimmedUsername, password, user);
            if (!outcome.isSuccess() && user == null && outcome.isUserNotFound()
                    && radiusLoginService != null && radiusLoginService.isEnabled()) {
                // LDAP 里没有这个人：不计 LDAP 的失败，改走 RADIUS（RADIUS 失败时再计一次）
                viaLdap = false;
                viaRadius = true;
            } else if (!outcome.isSuccess()) {
                if (outcome.countsAsFailure()) {
                    loginAttemptGuard.recordFailure(lockKey);
                }
                result.put("success", false);
                result.put("message", outcome.getMessage());
                if (outcome.getStatus() == LdapLoginService.Status.BAD_CREDENTIALS) {
                    result.put("code", LOGIN_CODE_BAD_CREDENTIALS);
                }
                return result;
            } else {
                user = outcome.getUser();
            }
        }
        if (viaRadius) {
            RadiusLoginService.Outcome outcome = radiusLoginService.login(trimmedUsername, password, user);
            if (!outcome.isSuccess()) {
                if (outcome.countsAsFailure()) {
                    loginAttemptGuard.recordFailure(lockKey);
                }
                result.put("success", false);
                result.put("message", outcome.getMessage());
                if (outcome.getStatus() == RadiusLoginService.Status.BAD_CREDENTIALS) {
                    result.put("code", LOGIN_CODE_BAD_CREDENTIALS);
                }
                return result;
            }
            user = outcome.getUser();
            // 审计沿用「登录」动作，摘要前标明来源
            request.setAttribute(AuditLogInterceptor.ATTR_REMARK, "【RADIUS】");
        } else if (!viaLdap && (user == null || !PasswordHasher.matches(password, user.getPassword()))) {
            loginAttemptGuard.recordFailure(lockKey);
            result.put("success", false);
            result.put("code", LOGIN_CODE_BAD_CREDENTIALS);
            result.put("message", "用户名或密码错误");
            return result;
        }
        if (user.getStatus() != null && user.getStatus() == 0) {
            result.put("success", false);
            result.put("code", LOGIN_CODE_DISABLED);
            result.put("message", "用户已禁用");
            return result;
        }

        if (!viaLdap && !viaRadius && PasswordHasher.needsUpgrade(user.getPassword())) {
            User upgrade = new User();
            upgrade.setId(user.getId());
            upgrade.setPassword(PasswordHasher.hash(password));
            userMapper.updateById(upgrade);
        }
        boolean mustChangePassword = isLocalUser(user) && PasswordPolicy.isWeak(user.getUsername(), password);

        if (twoFactorLoginGate.start(request, user, mustChangePassword, clock.getAsLong())
                == TwoFactorLoginGate.Outcome.NEED_CODE) {
            // 还差动态码：不绑定会话，也不清零失败次数（第二步通过后才算登录成功）
            result.put("success", false);
            result.put("step", "two_factor");
            result.put("username", user.getUsername());
            result.put("message", "请输入动态码");
            return result;
        }

        loginAttemptGuard.recordSuccess(trimmedUsername);
        loginAttemptGuard.recordSuccess(user.getUsername());
        return loginResult(request.getSession(false), user);
    }

    /**
     * 登录第二步：提交动态码（{@code code}）或恢复码（{@code recoveryCode}）。
     * <p>5 分钟内有效、最多 5 次；超过次数作废待验证状态并计一次登录失败（与账号锁定规则共用计数）。
     * 错误带机器可读的 {@code code}：two_factor.code_invalid / recovery_invalid（带 remainingAttempts）、
     * two_factor.too_many、two_factor.expired。</p>
     */
    @PostMapping("/two-factor/verify")
    public Map<String, Object> verifyTwoFactor(@RequestBody(required = false) Map<String, String> body,
                                               HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        Object pendingId = session != null ? session.getAttribute(TwoFactorSession.PENDING_USER_ID) : null;
        if (!(pendingId instanceof Long)) {
            return twoFactorFail("two_factor.expired", "验证已超时，请重新输入密码登录");
        }
        Object at = session.getAttribute(TwoFactorSession.PENDING_AT);
        if (!(at instanceof Long) || clock.getAsLong() - (Long) at > TwoFactorSession.PENDING_TTL_MILLIS) {
            TwoFactorSession.clearPending(session);
            return twoFactorFail("two_factor.expired", "验证已超时，请重新输入密码登录");
        }
        String username = (String) session.getAttribute(TwoFactorSession.PENDING_USERNAME);
        long lockedSeconds = loginAttemptGuard.lockedSeconds(username);
        if (lockedSeconds > 0) {
            TwoFactorSession.clearPending(session);
            return lockedResult(lockedSeconds);
        }
        User user = userMapper.selectById((Long) pendingId);
        if (user == null || (user.getStatus() != null && user.getStatus() == 0)) {
            TwoFactorSession.clearPending(session);
            return twoFactorFail("two_factor.expired", "验证已超时，请重新输入密码登录");
        }

        String code = body != null ? body.get("code") : null;
        String recoveryCode = body != null ? body.get("recoveryCode") : null;
        boolean useRecovery = StringUtils.hasText(recoveryCode);
        if (!useRecovery && !StringUtils.hasText(code)) {
            // 空提交不算一次尝试
            return twoFactorFail("two_factor.code_invalid", "请输入动态码",
                    TwoFactorSession.MAX_ATTEMPTS - attempts(session));
        }
        TwoFactorService.Verification v = twoFactorService.verify(user.getId(), code, recoveryCode);
        if (v == TwoFactorService.Verification.NOT_ENROLLED) {
            // 等待期间绑定被管理员重置：重新走一遍登录
            TwoFactorSession.clearPending(session);
            return twoFactorFail("two_factor.expired", "验证已超时，请重新输入密码登录");
        }
        if (!v.isOk()) {
            int used = attempts(session) + 1;
            if (used >= TwoFactorSession.MAX_ATTEMPTS) {
                TwoFactorSession.clearPending(session);
                loginAttemptGuard.recordFailure(username);
                return twoFactorFail("two_factor.too_many", "尝试次数过多，请重新输入密码登录");
            }
            session.setAttribute(TwoFactorSession.PENDING_ATTEMPTS, used);
            int remaining = TwoFactorSession.MAX_ATTEMPTS - used;
            return useRecovery
                    ? twoFactorFail("two_factor.recovery_invalid", "恢复码不正确或已经用过，还可以再试 " + remaining + " 次", remaining)
                    : twoFactorFail("two_factor.code_invalid", "动态码不正确，还可以再试 " + remaining + " 次", remaining);
        }

        boolean mustChangePassword = Boolean.TRUE.equals(session.getAttribute(TwoFactorSession.PENDING_MUST_CHANGE_PASSWORD));
        TwoFactorSession.clearPending(session);
        loginAttemptGuard.recordSuccess(username);
        Map<String, Object> result = loginResult(twoFactorLoginGate.login(request, user, mustChangePassword, false), user);
        if (v == TwoFactorService.Verification.RECOVERY_OK) {
            request.getSession().setAttribute(TwoFactorSession.RECOVERY_USED, Boolean.TRUE);
            result.put("recoveryCodeUsed", true);
            result.put("recoveryCodesLeft", twoFactorService.recoveryCodesLeft(user.getId()));
        }
        return result;
    }

    /**
     * 查询当前会话是否在等第二步（动态码）。单点登录回跳到 {@code /index.html?two_factor=1} 后，登录页用它取用户名并显示动态码表单。
     * <p>有未超时的待验证状态时返回 {@code {success:true, username}}，否则返回 two_factor.expired。只读，不计尝试次数。</p>
     */
    @GetMapping("/two-factor/pending")
    public Map<String, Object> pendingTwoFactor(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        Object pendingId = session != null ? session.getAttribute(TwoFactorSession.PENDING_USER_ID) : null;
        Object at = session != null ? session.getAttribute(TwoFactorSession.PENDING_AT) : null;
        if (!(pendingId instanceof Long) || !(at instanceof Long)
                || clock.getAsLong() - (Long) at > TwoFactorSession.PENDING_TTL_MILLIS) {
            return twoFactorFail("two_factor.expired", "验证已超时，请重新登录");
        }
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("username", session.getAttribute(TwoFactorSession.PENDING_USERNAME));
        return result;
    }

    /** 失败计数用的用户名：查到用户时用库里的用户名，查不到时用输入的 */
    private static String lockKey(String input, User user) {
        return user != null && StringUtils.hasText(user.getUsername()) ? user.getUsername().trim() : input;
    }

    /**
     * 登录（/login）失败时机器可读的 code，登录页按它选提示颜色；只加字段，message 文案不变。
     * 两步验证第二步、修改密码的锁定返回不带 code（旧登录页靠「没有 code」判断要回到账号密码表单）。
     */
    static final String LOGIN_CODE_LOCKED = "locked";
    static final String LOGIN_CODE_DISABLED = "disabled";
    static final String LOGIN_CODE_BAD_CREDENTIALS = "bad_credentials";

    private static Map<String, Object> withCode(Map<String, Object> result, String code) {
        result.put("code", code);
        return result;
    }

    private static Map<String, Object> lockedResult(long lockedSeconds) {
        Map<String, Object> result = new HashMap<>();
        result.put("success", false);
        result.put("message", "登录失败次数过多，请 " + ((lockedSeconds + 59) / 60) + " 分钟后再试");
        return result;
    }

    /** 组装登录成功的返回（会话已由 {@link TwoFactorLoginGate} 绑定） */
    private static Map<String, Object> loginResult(HttpSession session, User user) {
        boolean mustChangePassword = Boolean.TRUE.equals(session.getAttribute(MUST_CHANGE_PASSWORD_KEY));
        boolean mustEnroll = Boolean.TRUE.equals(session.getAttribute(TwoFactorSession.MUST_ENROLL));
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put(MUST_CHANGE_PASSWORD_KEY, mustChangePassword);
        result.put(TwoFactorSession.MUST_ENROLL, mustEnroll);
        result.put("token", session.getId());
        result.put("username", user.getUsername());
        result.put("roles", session.getAttribute("roles"));
        result.put("permissions", session.getAttribute("permissions"));
        result.put("message", "登录成功");
        return result;
    }

    private static int attempts(HttpSession session) {
        Object n = session.getAttribute(TwoFactorSession.PENDING_ATTEMPTS);
        return n instanceof Integer ? (Integer) n : 0;
    }

    private static Map<String, Object> twoFactorFail(String code, String message) {
        Map<String, Object> result = new HashMap<>();
        result.put("success", false);
        result.put("code", code);
        result.put("message", message);
        return result;
    }

    private static Map<String, Object> twoFactorFail(String code, String message, int remaining) {
        Map<String, Object> result = twoFactorFail(code, message);
        result.put("remainingAttempts", remaining);
        return result;
    }

    /**
     * 获取当前用户信息（含角色与权限码）
     */
    @GetMapping("/user")
    public Map<String, Object> getCurrentUser(HttpSession session) {
        Map<String, Object> result = new HashMap<>();

        String username = (String) session.getAttribute("user");
        Boolean authenticated = (Boolean) session.getAttribute("authenticated");

        Object uid = session.getAttribute("userId");
        if (Boolean.TRUE.equals(authenticated) && uid != null
                && sessionAccountChecker.check(session) != SessionAccountChecker.Status.OK) {
            // 登录后被禁用、删除，或改过密码、两步验证：这个接口不经过 AuthInterceptor 的登录校验，要自己作废会话，
            // 否则页面刷新时还会把它当成已登录
            session.invalidate();
            result.put("authenticated", false);
            return result;
        }
        User user = Boolean.TRUE.equals(authenticated) && username != null && uid instanceof Long
                ? userMapper.selectById((Long) uid) : null;

        if (user != null) {
            sessionPermissionResolver.resolvePermissions(session);
            result.put("username", username);
            result.put("authenticated", true);
            result.put("userId", uid);
            result.put("roles", session.getAttribute("roles"));
            result.put("permissions", session.getAttribute("permissions"));
            result.put(MUST_CHANGE_PASSWORD_KEY, Boolean.TRUE.equals(session.getAttribute(MUST_CHANGE_PASSWORD_KEY)));
            result.put("localUser", isLocalUser(user));
            result.put("twoFactor", twoFactorInfo(user, session));
        } else {
            result.put("authenticated", false);
        }

        return result;
    }

    /**
     * 修改密码（仅本地用户）：校验旧密码，新密码需 ≥ 8 位且不命中弱口令；成功后清除强制改密标记。
     */
    @PostMapping("/change-password")
    public Map<String, Object> changePassword(@RequestBody Map<String, String> body, HttpSession session) {
        Map<String, Object> result = new HashMap<>();
        result.put("success", false);

        Object userId = session.getAttribute("userId");
        if (!Boolean.TRUE.equals(session.getAttribute("authenticated")) || !(userId instanceof Long)) {
            result.put("message", "未登录，请先登录");
            return result;
        }
        User user = userMapper.selectById((Long) userId);
        if (user == null) {
            result.put("message", "用户不存在");
            return result;
        }
        if (!isLocalUser(user)) {
            result.put("message", "仅本地用户可修改密码，单点登录和 LDAP 用户请在对应系统中修改");
            return result;
        }

        String oldPassword = body != null ? body.get("oldPassword") : null;
        String newPassword = body != null ? body.get("newPassword") : null;
        if (!StringUtils.hasText(oldPassword) || !StringUtils.hasText(newPassword)) {
            result.put("message", "旧密码和新密码不能为空");
            return result;
        }
        // 旧密码连错和登录失败共用锁定计数：拿到会话的人不能借这个接口无限试原密码，换会话接着试也一样
        long lockedSeconds = loginAttemptGuard.lockedSeconds(user.getUsername());
        if (lockedSeconds > 0) {
            return lockedResult(lockedSeconds);
        }
        if (!PasswordHasher.matches(oldPassword, user.getPassword())) {
            loginAttemptGuard.recordFailure(user.getUsername());
            Object n = session.getAttribute(CHANGE_PASSWORD_FAILURES_KEY);
            int failures = (n instanceof Integer ? (Integer) n : 0) + 1;
            if (failures >= MAX_CHANGE_PASSWORD_FAILURES) {
                session.invalidate();
                result.put("message", "旧密码连续输错次数过多，请重新登录");
                return result;
            }
            session.setAttribute(CHANGE_PASSWORD_FAILURES_KEY, failures);
            result.put("message", "旧密码不正确，还可以再试 " + (MAX_CHANGE_PASSWORD_FAILURES - failures) + " 次");
            return result;
        }
        if (newPassword.length() < PasswordPolicy.MIN_LENGTH) {
            result.put("message", "新密码长度不能少于 " + PasswordPolicy.MIN_LENGTH + " 位");
            return result;
        }
        if (PasswordPolicy.isWeak(user.getUsername(), newPassword)) {
            result.put("message", "新密码过于简单（不能为常见弱口令或与用户名相同）");
            return result;
        }
        if (newPassword.equals(oldPassword)) {
            result.put("message", "新密码不能与旧密码相同");
            return result;
        }

        User update = new User();
        update.setId(user.getId());
        update.setPassword(PasswordHasher.hash(newPassword));
        userMapper.updateById(update);
        session.removeAttribute(MUST_CHANGE_PASSWORD_KEY);
        session.removeAttribute(CHANGE_PASSWORD_FAILURES_KEY);
        loginAttemptGuard.recordSuccess(user.getUsername());
        // 怀疑密码泄露时改密码：其他已登录的会话作废，当前会话保持登录
        sessionAccountChecker.revokeOtherSessions(user.getId(), session);

        result.put("success", true);
        result.put("message", "密码修改成功");
        return result;
    }

    /** {@code {policy, enrolled, eligible, mustEnroll, recoveryCodesLeft, recoveryCodeUsed}}；recoveryCodeUsed 是用恢复码登录后的一次性提示 */
    private Map<String, Object> twoFactorInfo(User user, HttpSession session) {
        Map<String, Object> info = new LinkedHashMap<>();
        boolean enrolled = twoFactorService.isEnrolled(user.getId());
        info.put("policy", twoFactorService.policy().code());
        info.put("enrolled", enrolled);
        info.put("eligible", twoFactorService.isEligible(user));
        info.put("mustEnroll", Boolean.TRUE.equals(session.getAttribute(TwoFactorSession.MUST_ENROLL)));
        info.put("recoveryCodesLeft", enrolled ? twoFactorService.recoveryCodesLeft(user.getId()) : 0);
        boolean recoveryUsed = Boolean.TRUE.equals(session.getAttribute(TwoFactorSession.RECOVERY_USED));
        if (recoveryUsed) {
            session.removeAttribute(TwoFactorSession.RECOVERY_USED);
        }
        info.put("recoveryCodeUsed", recoveryUsed);
        return info;
    }

    /** source 为空（历史数据）或 local 视为本地用户 */
    private static boolean isLocalUser(User user) {
        return !StringUtils.hasText(user.getSource()) || "local".equalsIgnoreCase(user.getSource().trim());
    }

    /**
     * 退出登录
     */
    @PostMapping("/logout")
    public Map<String, Object> logout(HttpSession session) {
        // OIDC 登录且身份源打开了「同时退出身份提供方」：返回 IdP 的登出地址，前端跳过去；取不到也照样退出
        String redirect = null;
        try {
            redirect = oidcLoginService != null ? oidcLoginService.rpLogoutUrl(session) : null;
        } catch (RuntimeException e) {
            log.warn("取 OIDC 登出地址失败，只退出本平台: {}", e.getMessage());
        }
        session.invalidate();
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("message", "退出成功");
        if (redirect != null) {
            result.put("redirect", redirect);
        }
        return result;
    }
}
