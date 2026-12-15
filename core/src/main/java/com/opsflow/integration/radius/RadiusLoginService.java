package com.opsflow.integration.radius;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.model.User;
import com.opsflow.service.account.ExternalAccountProvisioner;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 登录页的 RADIUS 认证与首次登录建号，规则照 LDAP（{@code LdapLoginService}）：
 * <ul>
 *   <li>本地已有来源不是 radius 的同名账号：只验本地密码，不走 RADIUS（防止 RADIUS 里的同名账号接管本地账号）；</li>
 *   <li>来源是 radius 的账号，或本地没有该账号且 RADIUS 已启用：走 RADIUS；</li>
 *   <li>LDAP 也启用时先 LDAP，LDAP 判定没有这个人才试 RADIUS（由 AuthController 决定）；</li>
 *   <li>首次登录按开关自动建号（默认开），来源 radius，不保存密码，按配置赋予默认角色。</li>
 * </ul>
 * 账号是否被禁用由调用方在认证通过后统一检查。
 */
@Slf4j
@Service
public class RadiusLoginService {

    public static final String SOURCE_RADIUS = "radius";

    /** user.username 是 varchar(50)：更长的用户名在平台里不可能有账号，不发 RADIUS 请求 */
    static final int MAX_PLATFORM_USERNAME = 50;

    @Autowired
    private RadiusConfigService radiusConfigService;

    @Autowired
    private RadiusAuthenticator radiusAuthenticator;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private ExternalAccountProvisioner accountProvisioner;

    public enum Status {
        SUCCESS,
        /** 用户名或密码错误：计入登录失败次数 */
        BAD_CREDENTIALS,
        /** 服务器都不可用：不计入失败次数 */
        UNAVAILABLE,
        /** 未启用或配置有误：不计入失败次数 */
        NOT_AVAILABLE,
        /** 服务器要求二次挑战（第一版不支持）：不计入失败次数 */
        CHALLENGE_UNSUPPORTED,
        /** 认证通过，但平台里没有账号且没开自动建号：不计入失败次数 */
        NO_ACCOUNT
    }

    public static final class Outcome {
        private final Status status;
        private final User user;
        private final String message;

        private Outcome(Status status, User user, String message) {
            this.status = status;
            this.user = user;
            this.message = message;
        }

        public Status getStatus() {
            return status;
        }

        public User getUser() {
            return user;
        }

        public String getMessage() {
            return message;
        }

        public boolean isSuccess() {
            return status == Status.SUCCESS;
        }

        public boolean countsAsFailure() {
            return status == Status.BAD_CREDENTIALS;
        }
    }

    public boolean isEnabled() {
        return radiusConfigService.load().isEnabled();
    }

    /**
     * 这次登录是否走 RADIUS
     *
     * @param localUser 本地同名账号，没有为 null
     */
    public boolean shouldUseRadius(User localUser) {
        if (localUser != null) {
            return SOURCE_RADIUS.equals(localUser.getSource());
        }
        return isEnabled();
    }

    /**
     * RADIUS 认证；本地没有账号时认证通过后按开关自动建号。
     */
    public Outcome login(String username, String password, User localUser) {
        RadiusSettings settings = radiusConfigService.load();
        if (!settings.isEnabled()) {
            return new Outcome(Status.NOT_AVAILABLE, null, "RADIUS 登录未启用，请联系管理员");
        }
        if (username == null || username.trim().length() > MAX_PLATFORM_USERNAME) {
            return new Outcome(Status.BAD_CREDENTIALS, null, "用户名或密码错误");
        }
        String server;
        try {
            server = radiusAuthenticator.authenticate(settings, username, password);
        } catch (RadiusAuthException e) {
            switch (e.getReason()) {
                case BAD_CREDENTIALS:
                    return new Outcome(Status.BAD_CREDENTIALS, null, "用户名或密码错误");
                case CHALLENGE:
                    log.warn("RADIUS 登录失败（服务器要求二次挑战）: user={}", username);
                    return new Outcome(Status.CHALLENGE_UNSUPPORTED, null,
                            "RADIUS 服务器要求二次挑战，当前版本不支持，请改用「密码+动态码」方式：把动态码直接接在密码后面输入");
                case UNAVAILABLE:
                    log.warn("RADIUS 登录失败（服务器不可用）: user={}, {}", username, e.getMessage());
                    return new Outcome(Status.UNAVAILABLE, null, "RADIUS 服务暂不可用，请稍后再试");
                default:
                    log.warn("RADIUS 登录失败（配置问题）: user={}, {}", username, e.getMessage());
                    return new Outcome(Status.NOT_AVAILABLE, null, "RADIUS 登录配置有误，请联系管理员");
            }
        }
        if (localUser != null) {
            return new Outcome(Status.SUCCESS, localUser, null);
        }
        if (!settings.isAutoCreateUser()) {
            log.info("RADIUS 认证通过但平台里没有账号，自动建号已关闭: user={}, server={}", username, server);
            return new Outcome(Status.NO_ACCOUNT, null,
                    "RADIUS 认证通过，但平台里还没有这个账号，请联系管理员先创建（来源选择 RADIUS）");
        }
        return new Outcome(Status.SUCCESS, provision(username.trim(), settings), null);
    }

    /** 首次登录建号（建号、分配默认角色用公共的 {@link ExternalAccountProvisioner}） */
    private User provision(String name, RadiusSettings settings) {
        User user;
        try {
            // 不保存 RADIUS 密码：本地存不可用的随机密码；RADIUS 不提供姓名、邮箱
            user = accountProvisioner.createAccount(name, null, null, null, SOURCE_RADIUS);
        } catch (DuplicateKeyException e) {
            // 并发的首次登录已建号
            User existing = userMapper.selectOne(new QueryWrapper<User>().eq("username", name).last("LIMIT 1"));
            if (existing != null) {
                return existing;
            }
            throw e;
        }
        accountProvisioner.assignRoleByCode(user, settings.getDefaultRole());
        log.info("RADIUS 用户首次登录，已自动创建本地账号: username={}, defaultRole={}", name,
                StringUtils.hasText(settings.getDefaultRole()) ? settings.getDefaultRole() : "(无)");
        return user;
    }
}
