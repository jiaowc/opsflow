package com.opsflow.web.audit;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 根据请求路径和方法得出审计日志的「模块」和「动作」中文名称。
 */
public final class AuditActionResolver {

    private static final Map<String, String> MODULES = new HashMap<>();
    private static final Map<String, String> ACTIONS = new HashMap<>();
    /** 末段名称有歧义（如 start、test、verify）的接口按完整路径匹配，优先于 ACTIONS */
    private static final Map<Pattern, String> PATH_ACTIONS = new LinkedHashMap<>();
    /** 通用配置接口按 configType 区分的动作名 */
    private static final Map<String, String> CONFIG_TYPE_ACTIONS = new HashMap<>();
    /** PUT / PATCH、DELETE 没有更具体的动作名时用的兜底名 */
    private static final String ACTION_UPDATE = "修改";
    private static final String ACTION_DELETE = "删除";

    /** 只读或高频无业务含义的写请求，不记审计 */
    private static final List<String> SKIP_PREFIXES = Arrays.asList(
            "/api/inbox/",
            "/api/feishu/callback",
            "/api/notify/wechatwork/callback",
            "/api/service/git/refs/",
            "/api/pipeline-template/check-variables",
            "/api/component/test/batch",
            "/api/audit/"
    );

    /** 这些模块的请求体可能含密钥/证书等，只记录路径不记录参数 */
    private static final Set<String> BODY_HIDDEN_MODULES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "credential", "system", "license", "webhook", "notify-channel", "notify"
    )));

    static {
        MODULES.put("task", "上线任务");
        MODULES.put("pipeline-run", "流水线运行");
        MODULES.put("build", "构建");
        MODULES.put("pipeline", "流水线配置");
        MODULES.put("pipeline-template", "流水线模版");
        MODULES.put("pipeline-step-def", "流水线步骤");
        MODULES.put("pipeline-view", "工作视图");
        MODULES.put("service", "服务");
        MODULES.put("env", "环境");
        MODULES.put("cluster", "集群");
        MODULES.put("node", "节点");
        MODULES.put("credential", "凭据");
        MODULES.put("component", "组件");
        MODULES.put("config-center", "配置中心");
        MODULES.put("approval", "审批");
        MODULES.put("user", "用户");
        MODULES.put("role", "角色");
        MODULES.put("permission", "权限");
        MODULES.put("system", "系统配置");
        MODULES.put("license", "License");
        MODULES.put("auth", "登录");
        MODULES.put("webhook", "Git Webhook");
        MODULES.put("project", "项目");
        MODULES.put("notify-channel", "通知通道");
        MODULES.put("notify", "通知设置");

        ACTIONS.put("create", "新增");
        ACTIONS.put("publish", "发布");
        ACTIONS.put("rollback", "回滚");
        ACTIONS.put("build", "执行构建");
        ACTIONS.put("start", "执行构建");
        ACTIONS.put("lock", "锁定");
        ACTIONS.put("unlock", "解锁");
        ACTIONS.put("submit-approval", "提交审批");
        ACTIONS.put("approve", "审批通过");
        ACTIONS.put("reject", "审批拒绝");
        ACTIONS.put("clone", "克隆");
        ACTIONS.put("test", "连通性测试");
        ACTIONS.put("check-env", "环境检查");
        ACTIONS.put("import", "导入");
        ACTIONS.put("login", "登录");
        ACTIONS.put("logout", "退出登录");
        ACTIONS.put("reorder", "调整排序");
        ACTIONS.put("config", "保存配置");
        ACTIONS.put("batch", "批量操作");
        ACTIONS.put("git", "推送触发构建");
        ACTIONS.put("webhook", "设置推送自动构建");
        ACTIONS.put("retention", "保留策略清理");
        ACTIONS.put("members", "调整项目成员");

        PATH_ACTIONS.put(Pattern.compile("^/api/auth/two-factor/verify$"), "两步验证登录");
        PATH_ACTIONS.put(Pattern.compile("^/api/auth/two-factor/enroll/start$"), "开始绑定两步验证");
        PATH_ACTIONS.put(Pattern.compile("^/api/auth/two-factor/enroll/confirm$"), "确认绑定两步验证");
        PATH_ACTIONS.put(Pattern.compile("^/api/auth/two-factor/recovery-codes/regenerate$"), "重新生成恢复码");
        PATH_ACTIONS.put(Pattern.compile("^/api/auth/two-factor/replace$"), "更换两步验证设备");
        PATH_ACTIONS.put(Pattern.compile("^/api/auth/two-factor/disable$"), "关闭两步验证");
        PATH_ACTIONS.put(Pattern.compile("^/api/user/\\d+/two-factor/reset$"), "重置两步验证");
        PATH_ACTIONS.put(Pattern.compile("^/api/auth/identities/[^/]+/bind$"), "绑定登录方式");
        // 这个地址只有 DELETE（解绑），列表是 /api/auth/identities
        PATH_ACTIONS.put(Pattern.compile("^/api/auth/identities/[^/]+$"), "解绑登录方式");
        PATH_ACTIONS.put(Pattern.compile("^/api/system/sso/[^/]+/test$"), "测试单点登录连接");
        PATH_ACTIONS.put(Pattern.compile("^/api/system/login-providers/test$"), "测试 OIDC 连接");
        // 这个地址的写操作只有 POST（新建）；修改、删除是 /{id}，按方法兜底为「修改」「删除」
        PATH_ACTIONS.put(Pattern.compile("^/api/system/login-providers$"), "新建 OIDC 身份源");
        PATH_ACTIONS.put(Pattern.compile("^/api/system/sso/[^/]+/member-check$"), "核对组织成员");
        PATH_ACTIONS.put(Pattern.compile("^/api/notify/office-settings$"), "保存办公平台通知");
        PATH_ACTIONS.put(Pattern.compile("^/api/notify/office-settings/test$"), "测试办公平台连接");
        PATH_ACTIONS.put(Pattern.compile("^/api/notify/office-settings/test-message$"), "发送办公平台测试消息");
        PATH_ACTIONS.put(Pattern.compile("^/api/pipeline-run/\\d+/retry$"), "从指定步骤重新运行");
        PATH_ACTIONS.put(Pattern.compile("^/api/task/\\d+/config-changes/\\d+/reveal$"), "查看配置原文");
        PATH_ACTIONS.put(Pattern.compile("^/api/task/\\d+/config-changes/\\d+/rollback$"), "回滚配置项");
        PATH_ACTIONS.put(Pattern.compile("^/api/task/\\d+/config-changes/rollback$"), "回滚全部配置");
        PATH_ACTIONS.put(Pattern.compile("^/api/config-center/components/\\d+/envs/\\d+/read$"), "读取线上配置");
        // 设置天数和恢复按配置文件都是 PUT 这个地址，新旧值写在审计备注里
        PATH_ACTIONS.put(Pattern.compile("^/api/system/retention/audit$"), "修改审计保留天数");

        CONFIG_TYPE_ACTIONS.put("security", "保存安全设置");
    }

    private AuditActionResolver() {
    }

    public static boolean shouldAudit(String method, String path) {
        if (path == null || !path.startsWith("/api/")) {
            return false;
        }
        if ("GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method)) {
            return false;
        }
        for (String prefix : SKIP_PREFIXES) {
            if (path.startsWith(prefix)) {
                return false;
            }
        }
        return true;
    }

    /** /api/task/12/publish → task */
    public static String moduleKey(String path) {
        String[] segments = segments(path);
        return segments.length > 0 ? segments[0] : "";
    }

    public static String moduleName(String path) {
        String key = moduleKey(path);
        return MODULES.getOrDefault(key, key);
    }

    /** 所有可能写进审计记录的模块名（界面按它们做多语言翻译，见扩展的审计页文案） */
    public static Set<String> moduleLabels() {
        return Collections.unmodifiableSet(new HashSet<>(MODULES.values()));
    }

    /** 所有可能写进审计记录的动作名（不含「方法 路径」形式的兜底值） */
    public static Set<String> actionLabels() {
        Set<String> labels = new HashSet<>(ACTIONS.values());
        labels.addAll(PATH_ACTIONS.values());
        labels.addAll(CONFIG_TYPE_ACTIONS.values());
        labels.add(ACTION_UPDATE);
        labels.add(ACTION_DELETE);
        return Collections.unmodifiableSet(labels);
    }

    public static boolean hideBody(String path) {
        return BODY_HIDDEN_MODULES.contains(moduleKey(path));
    }

    /** 带请求体里的 configType：通用配置接口（/api/system/config、/api/system/config/batch）按它细分 */
    public static String actionName(String method, String path, String configType) {
        if (configType != null && ("/api/system/config".equals(path) || "/api/system/config/batch".equals(path))) {
            String action = CONFIG_TYPE_ACTIONS.get(configType.trim().toLowerCase());
            if (action != null) {
                return action;
            }
        }
        return actionName(method, path);
    }

    public static String actionName(String method, String path) {
        for (Map.Entry<Pattern, String> entry : PATH_ACTIONS.entrySet()) {
            if (path != null && entry.getKey().matcher(path).matches()) {
                return entry.getValue();
            }
        }
        String[] segments = segments(path);
        for (int i = segments.length - 1; i >= 1; i--) {
            String seg = segments[i];
            if (isIdLike(seg)) {
                continue;
            }
            String action = ACTIONS.get(seg);
            if (action != null) {
                return action;
            }
            break;
        }
        switch (method) {
            case "PUT":
            case "PATCH":
                return ACTION_UPDATE;
            case "DELETE":
                return ACTION_DELETE;
            default:
                return method + " " + (segments.length > 1 ? segments[segments.length - 1] : "");
        }
    }

    private static String[] segments(String path) {
        String rest = path.startsWith("/api/") ? path.substring(5) : path;
        return Arrays.stream(rest.split("/")).filter(s -> !s.isEmpty()).toArray(String[]::new);
    }

    private static boolean isIdLike(String seg) {
        return seg.chars().allMatch(Character::isDigit);
    }
}
