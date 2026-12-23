package com.opsflow.service.account;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.util.PasswordHasher;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.model.User;
import com.opsflow.integration.ldap.LdapAuthException;
import com.opsflow.integration.ldap.LdapAuthenticator;
import com.opsflow.integration.ldap.LdapConfigService;
import com.opsflow.integration.ldap.LdapLoginService;
import com.opsflow.integration.ldap.LdapSettings;
import com.opsflow.integration.radius.RadiusLoginService;
import com.opsflow.service.ExternalIdentityService;
import com.opsflow.spi.LoginEntry;
import com.opsflow.spi.LoginEntryProvider;
import com.opsflow.web.security.LoginAttemptGuard;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import jakarta.servlet.http.HttpSession;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * 用户在个人设置里自助绑定 / 解绑外部登录方式（只限入口声明了 {@link LoginEntry#isBindable()} 的，如 OIDC 身份源）。
 * <ol>
 *   <li>发起（{@link #start}）：已登录、再输一次本平台密码（本地账号验本地密码，LDAP 账号验 LDAP，RADIUS 账号验 RADIUS；输错计入登录失败次数，
 *       与账号锁定共用），通过后在会话里记下「待绑定」，返回该方式的登录地址；</li>
 *   <li>浏览器走完外部登录回到平台，登录方式的回调先看 {@link #hasIntent}：有待绑定时调 {@link #complete}
 *       把外部用户 ID 绑到发起的账号，而不是用它登录；</li>
 *   <li>待绑定 {@value #INTENT_TTL_MILLIS} 毫秒（5 分钟）内有效、只能用一次。</li>
 * </ol>
 * 没有本平台密码的账号（来源是 OIDC、单点登录等，以及 RADIUS 登录已关闭时的 RADIUS 账号）不能自助绑定，由管理员处理。
 * 解绑（{@link #unbind}）时，这类账号至少要保留一种外部登录方式。
 */
@Slf4j
@Service
public class ExternalIdentityBindingService {

    /** 待绑定的有效期：5 分钟 */
    public static final long INTENT_TTL_MILLIS = 5 * 60 * 1000L;

    static final String INTENT_PROVIDER = "bindIntentProvider";
    static final String INTENT_USER_ID = "bindIntentUserId";
    static final String INTENT_AT = "bindIntentAt";

    public enum Outcome {
        /** 已绑定到发起的账号 */
        BOUND,
        /** 没有待绑定（或不是这个登录方式、会话已换账号） */
        NO_INTENT,
        /** 待绑定已超时 */
        EXPIRED,
        /** 这个外部账号已绑定到其他用户 */
        TAKEN
    }

    @Autowired(required = false)
    private List<LoginEntryProvider> entryProviders = new ArrayList<>();

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private ExternalIdentityService externalIdentityService;

    @Autowired
    private LdapConfigService ldapConfigService;

    @Autowired
    private LdapAuthenticator ldapAuthenticator;

    @Autowired
    private LoginAttemptGuard loginAttemptGuard;

    @Autowired
    private RadiusLoginService radiusLoginService;

    /** 测试里替换成固定时间 */
    private LongSupplier clock = System::currentTimeMillis;

    /** 可自助绑定的登录方式：{@code [{provider, label 或 labelKey, bound}]}，按登录页顺序 */
    public List<Map<String, Object>> list(Long userId) {
        List<String> bound = externalIdentityService.findProviders(userId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (LoginEntry entry : bindableEntries()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("provider", entry.getId());
            if (entry.getLabel() != null) {
                m.put("label", entry.getLabel());
            }
            if (entry.getLabelKey() != null) {
                m.put("labelKey", entry.getLabelKey());
            }
            m.put("bound", bound.contains(entry.getId()));
            out.add(m);
        }
        return out;
    }

    /**
     * 发起自助绑定：校验当前密码，记下待绑定。
     *
     * @return 该登录方式的登录地址，前端整页跳转过去
     */
    public String start(HttpSession session, String provider, String password) {
        LoginEntry entry = bindableEntry(provider);
        User user = currentUser(session);
        if (!StringUtils.hasText(password)) {
            throw new BusinessException("请输入当前密码");
        }
        String username = user.getUsername();
        long lockedSeconds = loginAttemptGuard.lockedSeconds(username);
        if (lockedSeconds > 0) {
            throw new BusinessException("登录失败次数过多，请 " + ((lockedSeconds + 59) / 60) + " 分钟后再试");
        }
        verifyPassword(user, password);
        loginAttemptGuard.recordSuccess(username);
        session.setAttribute(INTENT_PROVIDER, entry.getId());
        session.setAttribute(INTENT_USER_ID, user.getId());
        session.setAttribute(INTENT_AT, clock.getAsLong());
        return entry.getLoginUrl();
    }

    /** 会话里有没有这个登录方式的待绑定（不判断是否超时，超时由 {@link #complete} 处理） */
    public boolean hasIntent(HttpSession session, String provider) {
        return session != null && provider != null && provider.equals(session.getAttribute(INTENT_PROVIDER));
    }

    /** 外部登录回来后完成绑定；不管结果如何都作废待绑定 */
    public Outcome complete(HttpSession session, String provider, String subject) {
        if (!hasIntent(session, provider)) {
            return Outcome.NO_INTENT;
        }
        Object intentUser = session.getAttribute(INTENT_USER_ID);
        Object at = session.getAttribute(INTENT_AT);
        clearIntent(session);
        if (!(intentUser instanceof Long) || !intentUser.equals(session.getAttribute("userId"))
                || !Boolean.TRUE.equals(session.getAttribute("authenticated"))) {
            return Outcome.NO_INTENT;
        }
        if (!(at instanceof Long) || clock.getAsLong() - (Long) at > INTENT_TTL_MILLIS) {
            return Outcome.EXPIRED;
        }
        try {
            externalIdentityService.bind((Long) intentUser, provider, subject);
        } catch (BusinessException e) {
            log.warn("自助绑定失败：外部账号已对应到其他用户: provider={}, userId={}", provider, intentUser);
            return Outcome.TAKEN;
        }
        log.info("用户自助绑定外部登录方式: provider={}, userId={}", provider, intentUser);
        return Outcome.BOUND;
    }

    /** 解绑当前用户的某个可自助绑定的登录方式 */
    public void unbind(HttpSession session, String provider) {
        LoginEntry entry = bindableEntry(provider);
        User user = currentUser(session);
        if (!hasPlatformPassword(user)) {
            List<String> bound = externalIdentityService.findProviders(user.getId());
            long others = bound.stream().filter(p -> !p.equals(entry.getId())).count();
            if (others == 0) {
                throw new BusinessException(isRadius(user)
                        ? "RADIUS 登录已关闭，这个账号现在只能用外部登录方式登录，至少要保留一种"
                        : "至少要保留一种能登录的方式");
            }
        }
        externalIdentityService.bind(user.getId(), entry.getId(), null);
        log.info("用户解绑外部登录方式: provider={}, userId={}", entry.getId(), user.getId());
    }

    private static void clearIntent(HttpSession session) {
        session.removeAttribute(INTENT_PROVIDER);
        session.removeAttribute(INTENT_USER_ID);
        session.removeAttribute(INTENT_AT);
    }

    private void verifyPassword(User user, String password) {
        if (isRadius(user)) {
            verifyRadiusPassword(user, password);
            return;
        }
        if (!hasPlatformPassword(user)) {
            throw new BusinessException("该账号没有本平台密码，不能自助绑定，请联系管理员");
        }
        if (LdapLoginService.SOURCE_LDAP.equalsIgnoreCase(trim(user.getSource()))) {
            LdapSettings settings = ldapConfigService.load();
            if (!settings.isEnabled()) {
                throw new BusinessException("LDAP 登录未启用，请联系管理员");
            }
            try {
                ldapAuthenticator.authenticate(settings, user.getUsername(), password);
            } catch (LdapAuthException e) {
                if (e.getReason() == LdapAuthException.Reason.BAD_CREDENTIALS) {
                    loginAttemptGuard.recordFailure(user.getUsername());
                    throw new BusinessException("密码不正确");
                }
                if (e.getReason() == LdapAuthException.Reason.UNAVAILABLE) {
                    throw new BusinessException("LDAP 服务暂不可用，请稍后再试");
                }
                throw new BusinessException("LDAP 登录配置有误，请联系管理员");
            }
            return;
        }
        if (!PasswordHasher.matches(password, user.getPassword())) {
            loginAttemptGuard.recordFailure(user.getUsername());
            throw new BusinessException("密码不正确");
        }
    }

    /**
     * RADIUS 账号：用登录页同一套 RADIUS 认证校验当前密码（只校验，不建号）。
     * 密码错误计入登录失败次数；服务器不可用、要求二次挑战、配置有误不计。RADIUS 已关闭时不能校验。
     */
    private void verifyRadiusPassword(User user, String password) {
        if (!radiusLoginService.isEnabled()) {
            throw new BusinessException("RADIUS 登录已关闭，不能验证当前密码，请联系管理员");
        }
        RadiusLoginService.Outcome outcome = radiusLoginService.login(user.getUsername(), password, user);
        if (outcome.isSuccess()) {
            return;
        }
        if (outcome.countsAsFailure()) {
            loginAttemptGuard.recordFailure(user.getUsername());
            throw new BusinessException("密码不正确");
        }
        throw new BusinessException(outcome.getMessage());
    }

    /**
     * 能不能用本平台的密码登录：来源为空（历史数据）、local、ldap 的账号可以；
     * radius 账号在 RADIUS 登录启用时可以（关闭时只能用外部登录方式）
     */
    private boolean hasPlatformPassword(User user) {
        String source = trim(user.getSource());
        if (RadiusLoginService.SOURCE_RADIUS.equalsIgnoreCase(source)) {
            return radiusLoginService.isEnabled();
        }
        return source.isEmpty() || "local".equalsIgnoreCase(source) || LdapLoginService.SOURCE_LDAP.equalsIgnoreCase(source);
    }

    private static boolean isRadius(User user) {
        return RadiusLoginService.SOURCE_RADIUS.equalsIgnoreCase(trim(user.getSource()));
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    private User currentUser(HttpSession session) {
        Object userId = session != null ? session.getAttribute("userId") : null;
        if (session == null || !Boolean.TRUE.equals(session.getAttribute("authenticated")) || !(userId instanceof Long)) {
            throw new BusinessException("未登录，请先登录");
        }
        User user = userMapper.selectById((Long) userId);
        if (user == null) {
            throw new BusinessException("用户不存在");
        }
        return user;
    }

    private LoginEntry bindableEntry(String provider) {
        return bindableEntries().stream()
                .filter(e -> e.getId().equals(provider))
                .findFirst()
                .orElseThrow(() -> new BusinessException("该登录方式不支持自助绑定"));
    }

    private List<LoginEntry> bindableEntries() {
        List<LoginEntry> all = new ArrayList<>();
        for (LoginEntryProvider p : entryProviders) {
            try {
                List<LoginEntry> entries = p.loginEntries();
                if (entries != null) {
                    entries.stream().filter(Objects::nonNull).filter(LoginEntry::isBindable).forEach(all::add);
                }
            } catch (RuntimeException e) {
                log.warn("读取登录入口失败，已跳过: {}, {}", p.getClass().getSimpleName(), e.getMessage());
            }
        }
        all.sort(Comparator.comparingInt(LoginEntry::getOrder));
        return all;
    }
}
