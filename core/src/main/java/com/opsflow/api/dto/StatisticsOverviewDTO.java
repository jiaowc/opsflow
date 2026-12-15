package com.opsflow.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 首页统计概览
 */
@Data
public class StatisticsOverviewDTO {

    /** 运行中列表的条数上限（保留给二次开发） */
    public static final int RECENT_LIMIT = 8;

    /** 最近失败列表的条数上限（含企业版并入的失败上线任务） */
    public static final int RECENT_FAILURE_LIMIT = 3;

    /** 首屏行动指标 */
    private ActionSummary action = new ActionSummary();

    /** 近 7 日构建趋势 */
    private List<DayTrend> buildTrend = new ArrayList<>();

    /** 发布漏斗；只有扩展填写时才有值，为 null 时页面不显示 */
    private DeployFunnel deployFunnel;

    /** 运行中的流水线 */
    private List<RecentItem> runningJobs = new ArrayList<>();

    /** 最近失败（流水线，以及扩展追加的条目） */
    private List<RecentItem> recentFailures = new ArrayList<>();

    /** 可访问的流水线视图快捷入口 */
    private List<ViewShortcut> views = new ArrayList<>();

    @Data
    public static class ActionSummary {
        /** 待审批数；只有扩展填写时才有值，为 null 时页面不显示 */
        private Long pendingApprovals;
        private long unreadInbox;
        private long runningJobs;
        private long todayBuilds;
        private long todaySuccess;
        private long todayFailed;
        /** 0-100，今日无构建时为 null */
        private Double todaySuccessRate;
        private long offlineNodes;
        private long totalNodes;
    }

    @Data
    public static class DayTrend {
        private String date;
        private long success;
        private long failed;
        private long total;
    }

    @Data
    public static class DeployFunnel {
        private long pendingApproval;
        private long approvedPending;
        private long deploying;
        private long success;
        private long failed;
    }

    /**
     * 「最近失败」按真实时间倒序后截断到 limit。按 sortTime 排，没有 sortTime 的（如未设置它的扩展）排在最后；
     * 不能用 timeText 排：它只有月日，跨年时顺序会乱。社区版和企业版扩展共用。
     */
    public static List<RecentItem> sortAndTrimRecent(List<RecentItem> items, int limit) {
        items.sort(Comparator.comparing(RecentItem::getSortTime,
                Comparator.nullsLast(Comparator.reverseOrder())));
        while (items.size() > limit) {
            items.remove(items.size() - 1);
        }
        return items;
    }

    @Data
    public static class RecentItem {
        private String type; // job，或扩展自定义的类型
        private Long id;
        private String title;
        private String meta;
        private String status;
        private String timeText;
        private String linkSection; // 点击后跳转的页面 section id
        /** 第一个失败阶段名（只有流水线构建有，其他类型或没有失败阶段为 null） */
        private String failedStage;
        /** 失败原因摘要：失败阶段 error_message 首行，没有则取任务级 error_message 首行；当前用户没有 pipeline:view 时为 null */
        private String reason;
        /** 时间戳（毫秒），前端据此显示相对时间；timeText 保留兼容 */
        private Long timeMillis;
        /** 排序用的完整时间（timeText 只有月日，跨年时按字符串排会乱），不返回给前端 */
        @JsonIgnore
        private LocalDateTime sortTime;
    }

    @Data
    public static class ViewShortcut {
        private Long id;
        private String name;
        private Long envId;
        private String envName;
    }
}
