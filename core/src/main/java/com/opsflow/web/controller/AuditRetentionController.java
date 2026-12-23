package com.opsflow.web.controller;

import com.opsflow.service.AuditRetentionService;
import com.opsflow.service.PermissionService;
import com.opsflow.web.audit.AuditLogInterceptor;
import com.opsflow.web.security.RequiresPermission;
import com.opsflow.web.security.SessionPermissionResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 操作审计保留天数：查看（审计查看或系统配置权限）、修改和预览（系统配置权限）。
 * 构建日志和构建记录的天数仍只在配置文件里改。
 */
@RestController
@RequestMapping("/api/system/retention/audit")
public class AuditRetentionController {

    private static final String SYSTEM_CONFIG = "system:config";

    @Autowired
    private AuditRetentionService auditRetentionService;

    @Autowired
    private SessionPermissionResolver sessionPermissionResolver;

    @Autowired
    private PermissionService permissionService;

    @RequiresPermission({"audit:view", SYSTEM_CONFIG})
    @GetMapping
    public Map<String, Object> get(HttpSession session) {
        return withCanEdit(session);
    }

    /** {@code {days}} 保存为页面设置；{@code {reset:true}} 删除页面设置，恢复按配置文件。返回同 GET */
    @RequiresPermission(SYSTEM_CONFIG)
    @PutMapping
    public Map<String, Object> update(@RequestBody(required = false) Map<String, Object> body,
                                      HttpSession session, HttpServletRequest request) {
        String before = describe(auditRetentionService.status());
        String after;
        if (body != null && Boolean.TRUE.equals(body.get("reset"))) {
            auditRetentionService.reset();
            after = "恢复按配置文件（" + daysText(auditRetentionService.effectiveDays()) + "）";
        } else {
            int days = auditRetentionService.parseDays(body != null ? body.get("days") : null);
            auditRetentionService.save(days);
            after = daysText(days);
        }
        request.setAttribute(AuditLogInterceptor.ATTR_REMARK, "审计保留天数：" + before + " → " + after);
        return withCanEdit(session);
    }

    /** 按 days 天现在会删掉多少条审计，只统计不删除 */
    @RequiresPermission(SYSTEM_CONFIG)
    @GetMapping("/preview")
    public Map<String, Object> preview(@RequestParam(required = false) String days) {
        int n = auditRetentionService.parseDays(parseInteger(days));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", n);
        out.put("wouldDelete", auditRetentionService.countExpired(n));
        return out;
    }

    private Map<String, Object> withCanEdit(HttpSession session) {
        Map<String, Object> out = auditRetentionService.status();
        out.put("canEdit", permissionService.hasAnyPermission(
                sessionPermissionResolver.resolvePermissions(session), SYSTEM_CONFIG));
        return out;
    }

    /** 查询参数按整数解析，不是整数时交给 parseDays 报统一的提示 */
    private static Object parseInteger(String text) {
        if (text == null || !text.trim().matches("-?\\d{1,9}")) {
            return text;
        }
        return Integer.valueOf(text.trim());
    }

    private static String describe(Map<String, Object> status) {
        String text = daysText((Integer) status.get("days"));
        return "config".equals(status.get("source")) ? text + "（配置文件）" : text;
    }

    private static String daysText(int days) {
        return days == 0 ? "永久保留" : days + " 天";
    }
}
