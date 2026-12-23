package com.opsflow.web.interceptor;

import com.opsflow.service.PermissionService;
import com.opsflow.web.controller.AuthController;
import com.opsflow.web.exception.ErrorResponses;
import com.opsflow.web.security.RequiresPermission;
import com.opsflow.web.security.SessionAccountChecker;
import com.opsflow.web.security.SessionPermissionResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.util.Collections;
import java.util.List;

/**
 * 认证 + 权限拦截器
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    /** 开发阶段可临时设为 true 跳过登录；生产/正式环境必须为 false */
    private static final boolean DEV_DISABLE_LOGIN_CHECK = false;

    @Value("${opsflow.dev-user-name:${user.name:admin}}")
    private String devUserName;

    @Autowired
    private PermissionService permissionService;

    @Autowired
    private SessionPermissionResolver sessionPermissionResolver;

    @Autowired
    private SessionAccountChecker sessionAccountChecker;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (DEV_DISABLE_LOGIN_CHECK) {
            HttpSession session = request.getSession(true);
            session.setAttribute("user", devUserName);
            session.setAttribute("authenticated", true);
            session.setAttribute("roles", Collections.singletonList("ADMIN"));
            session.setAttribute("permissions", Collections.singletonList(PermissionService.WILDCARD));
            return true;
        }

        String path = request.getRequestURI();
        if (path.startsWith("/css/") ||
            path.startsWith("/js/") ||
            path.startsWith("/index.html") ||
            path.equals("/") ||
            path.equals("/health") ||
            path.startsWith("/api/health") ||
            path.startsWith("/api/system/version") ||
            path.startsWith("/api/auth/login") ||
            path.startsWith("/api/auth/user") ||
            path.startsWith("/api/auth/logout")) {
            return true;
        }

        if (path.startsWith("/api/")) {
            HttpSession session = request.getSession(false);
            if (session == null || session.getAttribute("authenticated") == null
                    || session.getAttribute("userId") == null) {
                reject(response, HttpStatus.UNAUTHORIZED, "未登录，请先登录", null);
                return false;
            }
            SessionAccountChecker.Status status = sessionAccountChecker.check(session);
            if (status != SessionAccountChecker.Status.OK) {
                // 账号在登录之后被禁用、删除，或改过密码、两步验证：旧会话立即作废，而不是等它自己过期
                session.invalidate();
                reject(response, HttpStatus.UNAUTHORIZED,
                        status == SessionAccountChecker.Status.REVOKED
                                ? "登录凭证已变更，请重新登录" : "账号已被禁用或删除，请重新登录", null);
                return false;
            }
            if (Boolean.TRUE.equals(session.getAttribute(AuthController.MUST_CHANGE_PASSWORD_KEY))
                    && !path.startsWith("/api/auth/")) {
                reject(response, HttpStatus.FORBIDDEN, "请先修改初始密码", null);
                return false;
            }
            if (Boolean.TRUE.equals(session.getAttribute(com.opsflow.web.security.TwoFactorSession.MUST_ENROLL))
                    && !path.startsWith("/api/auth/")) {
                reject(response, HttpStatus.FORBIDDEN, "请先绑定两步验证", "two_factor.must_enroll");
                return false;
            }
            if (!checkPermission(handler, session, response)) {
                return false;
            }
        }

        return true;
    }

    private boolean checkPermission(Object handler, HttpSession session, HttpServletResponse response) throws Exception {
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }
        HandlerMethod method = (HandlerMethod) handler;
        RequiresPermission annotation = method.getMethodAnnotation(RequiresPermission.class);
        if (annotation == null) {
            annotation = method.getBeanType().getAnnotation(RequiresPermission.class);
        }
        if (annotation == null || annotation.value().length == 0) {
            return true;
        }

        List<String> permissions = sessionPermissionResolver.resolvePermissions(session);
        if (permissionService.hasAnyPermission(permissions, annotation.value())) {
            return true;
        }
        reject(response, HttpStatus.FORBIDDEN, "无权限执行此操作", null);
        return false;
    }

    /** 拒绝请求：error 和 message 都用同一句说明（前端两个字段都可能读） */
    private static void reject(HttpServletResponse response, HttpStatus status, String message, String code)
            throws Exception {
        ErrorResponses.writeJson(response, status, message, message, code);
    }
}
