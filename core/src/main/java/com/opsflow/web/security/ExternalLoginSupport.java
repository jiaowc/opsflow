package com.opsflow.web.security;

import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.model.User;
import com.opsflow.service.ExternalIdentityService;
import com.opsflow.service.account.ExternalLoginMethod;
import com.opsflow.service.account.ExternalProfile;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.Function;

/**
 * 外部登录（OIDC 身份源，以及企业版的飞书、企业微信、钉钉）共用的流程：
 * state 防 CSRF、按 user_external_identity 找本地用户、首次登录自动建号、禁用检查、资料同步、按两步验证策略完成登录。
 * <p>来源为 local / ldap 的账号和账号密码登录一样受两步验证策略约束：已绑定验证器时回到登录页输入动态码
 * （{@value #TWO_FACTOR_REDIRECT}），全员强制且未绑定时登录后先绑定。失败时回跳登录页 {@code /index.html?sso_error=}。</p>
 * <p>只新建，绝不按邮箱、手机号关联已有账号；怎么建号、要不要同步资料由调用方通过 {@link ExternalLoginOptions} 决定。</p>
 */
@Slf4j
@Component
public class ExternalLoginSupport {

    /** 还要动态码时回到登录页输入（第二步走 /api/auth/two-factor/verify） */
    public static final String TWO_FACTOR_REDIRECT = "/index.html?two_factor=1";

    /** 登录成功后的控制台首页 */
    public static final String HOME_REDIRECT = "/statistics";

    /** 登录页地址：失败时直接跳登录页并带上提示，不经过 / 再转一次 */
    public static final String ERROR_REDIRECT_PREFIX = "/index.html?sso_error=";

    @Autowired
    private ExternalIdentityService externalIdentityService;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private TwoFactorLoginGate twoFactorLoginGate;

    /** 生成 state 放进 session（每种登录方式一份） */
    public String newState(HttpSession session, String provider) {
        String state = UUID.randomUUID().toString().replace("-", "");
        session.setAttribute(stateKey(provider), state);
        return state;
    }

    /** 校验并作废 state（不管对不对都作废，只能用一次） */
    public boolean checkState(HttpSession session, String provider, String state) {
        Object expected = session.getAttribute(stateKey(provider));
        session.removeAttribute(stateKey(provider));
        return StringUtils.hasText(state) && expected != null && state.equals(String.valueOf(expected));
    }

    /**
     * 按外部用户 ID 登录：对应不到本地用户时按 options 自动建号或回跳提示，用户不存在、已禁用时回跳错误；
     * 成功后按两步验证策略进入第二步或跳到控制台首页。
     *
     * @param subject 外部用户 ID（已按该登录方式的规则归一化）
     * @return 是否走完了登录（已登录，或进入两步验证第二步）；回跳错误时为 false
     */
    public boolean finishLogin(ExternalLoginMethod method, String subject, ExternalLoginOptions options,
                            HttpServletRequest request, HttpServletResponse response) throws IOException {
        Long userId = externalIdentityService.findUserId(method.getIdentityProvider(), subject);
        User user;
        boolean created = false;
        if (userId != null) {
            user = userMapper.selectById(userId);
        } else if (options.getProvisioner() != null) {
            created = true;
            user = options.getProvisioner().apply(loadProfile(method, subject, options.getProfileLoader()));
            if (user == null) {
                redirectError(response, "自动创建本地账号失败，请联系管理员");
                return false;
            }
        } else {
            redirectError(response, options.getNotBoundMessage());
            return false;
        }
        if (user == null) {
            redirectError(response, "对应的本地用户不存在");
            return false;
        }
        if (user.getStatus() != null && user.getStatus() == 0) {
            redirectError(response, "用户已禁用");
            return false;
        }
        // 刚建的账号资料就是刚取的，不再重复同步；同步规则不适用的账号不取资料，省一次接口调用
        ExternalProfileSync sync = options.getProfileSync();
        if (!created && options.getProfileLoader() != null && sync != null && sync.appliesTo(user)) {
            // 取资料失败时 loadProfile 已打 warn，按空资料处理，本地值不变
            sync.sync(user, loadProfile(method, subject, options.getProfileLoader()));
        }
        completeLogin(user, request, response);
        return true;
    }

    /** 取外部资料：失败或没有时按空资料处理，只打 warn，不影响登录 */
    private static ExternalProfile loadProfile(ExternalLoginMethod method, String subject,
                                               Function<String, ? extends ExternalProfile> loader) {
        if (loader == null) {
            return ExternalProfile.empty();
        }
        try {
            ExternalProfile profile = loader.apply(subject);
            return profile != null ? profile : ExternalProfile.empty();
        } catch (RuntimeException e) {
            log.warn("取{}成员资料失败，按空资料处理: subject={}, {}", method.getDisplayName(), subject, e.getMessage());
            return ExternalProfile.empty();
        }
    }

    /**
     * 已确认对应的本地用户（存在且未停用）之后完成登录：按两步验证策略进入第二步或直接登录。
     */
    public void completeLogin(User user, HttpServletRequest request, HttpServletResponse response) throws IOException {
        TwoFactorLoginGate.Outcome outcome = twoFactorLoginGate.start(request, user, false, System.currentTimeMillis());
        response.sendRedirect(outcome == TwoFactorLoginGate.Outcome.NEED_CODE ? TWO_FACTOR_REDIRECT : HOME_REDIRECT);
    }

    public void redirectError(HttpServletResponse response, String message) throws IOException {
        response.sendRedirect(errorUrl(message));
    }

    public static String errorUrl(String message) throws IOException {
        return ERROR_REDIRECT_PREFIX + URLEncoder.encode(message != null ? message : "登录失败", StandardCharsets.UTF_8.name());
    }

    private static String stateKey(String provider) {
        return "SSO_STATE_" + provider;
    }
}
