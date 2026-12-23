package com.opsflow.web.security;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpSession;
import java.util.List;

/**
 * 登录成功后把用户身份、权限和凭证版本号写进 session。这里不检查两步验证：登录入口应调用 {@link TwoFactorLoginGate}，
 * 由它按两步验证策略决定进入第二步还是调用本类绑定会话。
 */
@Component
public class LoginSessionBinder {

    @Autowired
    private SessionPermissionResolver sessionPermissionResolver;

    @Autowired
    private SessionAccountChecker sessionAccountChecker;

    public void bind(HttpSession session, String username, Long userId,
                     List<String> roles, List<String> permissions) {
        session.setAttribute("user", username);
        session.setAttribute("authenticated", true);
        session.setAttribute("userId", userId);
        sessionPermissionResolver.bind(session, roles, permissions);
        sessionAccountChecker.remember(session, userId);
    }
}
