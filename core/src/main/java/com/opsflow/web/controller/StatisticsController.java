package com.opsflow.web.controller;

import com.opsflow.api.dto.StatisticsOverviewDTO;
import com.opsflow.service.PermissionService;
import com.opsflow.service.StatisticsService;
import com.opsflow.web.security.RequiresPermission;
import com.opsflow.web.security.SessionPermissionResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpSession;

/**
 * 首页统计概览
 */
@RestController
@RequestMapping("/api/statistics")
public class StatisticsController {

    @Autowired
    private StatisticsService statisticsService;

    @Autowired
    private SessionPermissionResolver sessionPermissionResolver;

    @Autowired
    private PermissionService permissionService;

    /** statistics:view 或 pipeline:view 任一即可；最近失败的原因来自阶段日志，只给有 pipeline:view（或 *）的用户 */
    @RequiresPermission({"statistics:view", "pipeline:view"})
    @GetMapping("/overview")
    public StatisticsOverviewDTO overview(HttpSession session) {
        boolean includeReason = permissionService.hasAnyPermission(
                sessionPermissionResolver.resolvePermissions(session), "pipeline:view");
        return statisticsService.getOverview(includeReason);
    }
}
