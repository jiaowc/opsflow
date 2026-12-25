package com.opsflow.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 守护 Flyway 版本文件：命名、版本连续，V1 初始表结构、V2 默认数据的内容。
 * <p>
 * 对 V1、V2 检查约定好的「最终状态」：预置角色的权限、默认步骤超时、模版名称、必须有的表和列。
 * 迁移本身的执行在真实 MySQL 上验证，这里只做不依赖数据库的静态检查。
 * </p>
 */
class DbMigrationFilesTest {

    private static final Pattern FILE_NAME = Pattern.compile("V(\\d+)__([a-z0-9_]+)\\.sql");
    private static final Pattern INSERT_TABLE = Pattern.compile("(?m)^INSERT INTO `(\\w+)`");
    private static final String QUOTED = "'(" + MigrationSqlPatterns.QUOTED_BODY + ")'";

    private static TreeMap<Integer, Resource> migrations() throws Exception {
        TreeMap<Integer, Resource> byVersion = new TreeMap<>();
        for (Resource resource : new PathMatchingResourcePatternResolver().getResources("classpath:db/migration/*")) {
            String name = resource.getFilename();
            Matcher matcher = FILE_NAME.matcher(name == null ? "" : name);
            assertTrue(matcher.matches(), "版本文件命名应为 V<序号>__<小写英文描述>.sql，实际: " + name);
            int version = Integer.parseInt(matcher.group(1));
            assertFalse(byVersion.containsKey(version), "版本号重复: " + version);
            byVersion.put(version, resource);
        }
        return byVersion;
    }

    private static String read(Resource resource) throws Exception {
        return StreamUtils.copyToString(resource.getInputStream(), StandardCharsets.UTF_8);
    }

    private static String schema() throws Exception {
        return read(migrations().get(1));
    }

    private static String seed() throws Exception {
        return read(migrations().get(2));
    }

    /** V1 里某张表的建表语句 */
    private static String createTable(String table) throws Exception {
        Matcher m = Pattern.compile("(?s)CREATE TABLE `" + table + "` \\(.*?\\n\\) ENGINE=[^;]*;").matcher(schema());
        assertTrue(m.find(), "V1 缺少表 " + table);
        return m.group();
    }

    /** V2 某张表的每一行：去掉 VALUES 前缀后的值列表原文 */
    private static List<String> rows(String table) throws Exception {
        Matcher m = Pattern.compile("(?m)^INSERT INTO `" + table + "` \\([^)]*\\) VALUES \\((.*)\\);$").matcher(seed());
        List<String> rows = new ArrayList<>();
        while (m.find()) {
            rows.add(m.group(1));
        }
        return rows;
    }

    /** 角色代码 → 拥有的权限码 */
    private static Map<String, Set<String>> grantsByRole() throws Exception {
        Map<String, String> roleCode = idToCode("role", Pattern.compile("^(\\d+)," + QUOTED + "," + QUOTED + ","), 3);
        Map<String, String> permCode = idToCode("permission", Pattern.compile("^(\\d+)," + QUOTED + "," + QUOTED + ","), 3);
        Map<String, Set<String>> grants = new HashMap<>();
        for (String row : rows("role_permission")) {
            String[] cols = row.split(",");
            String role = roleCode.get(cols[1]);
            String perm = permCode.get(cols[2]);
            assertNotNull(role, "role_permission 引用了不存在的角色: " + row);
            assertNotNull(perm, "role_permission 引用了不存在的权限: " + row);
            grants.computeIfAbsent(role, k -> new TreeSet<>()).add(perm);
        }
        return grants;
    }

    private static Map<String, String> idToCode(String table, Pattern row, int codeGroup) throws Exception {
        Map<String, String> map = new HashMap<>();
        for (String values : rows(table)) {
            Matcher m = row.matcher(values);
            assertTrue(m.find(), table + " 行格式不符: " + values);
            map.put(m.group(1), m.group(codeGroup));
        }
        return map;
    }

    private static Set<String> codes(String... codes) {
        return new TreeSet<>(Arrays.asList(codes));
    }

    /** 新角色和收窄后的运维都带上的查看权限 */
    private static final List<String> VIEW = Arrays.asList("statistics:view", "pipeline:view", "deploy:view", "service:view",
            "env:view", "cluster:view", "approval:view", "node:view");

    private static Set<String> viewPlus(String... codes) {
        Set<String> set = codes(codes);
        set.addAll(VIEW);
        return set;
    }

    // ---------- 文件 ----------

    @Test
    void versionsAreContinuousFromOne() throws Exception {
        List<Integer> versions = new ArrayList<>(migrations().keySet());
        for (int i = 0; i < versions.size(); i++) {
            assertEquals(i + 1, versions.get(i), "版本号应从 1 开始连续，不能跳号: " + versions);
        }
        assertTrue(versions.size() >= 2, "V1 初始表结构、V2 默认数据必须存在");
    }

    @Test
    void v1DescriptionIdentifiesDatabasesCreatedByThisVersion() throws Exception {
        // 迁移历史里 V1 的描述用来区分旧版本建的库（描述是 baseline schema、initial schema），文件名和常量要一致
        Matcher m = FILE_NAME.matcher(migrations().get(1).getFilename());
        assertTrue(m.matches());
        assertEquals(DbMigrations.INITIAL_SCHEMA_DESCRIPTION, m.group(2).replace('_', ' '));
    }

    // ---------- V1 初始表结构 ----------

    @Test
    void initialSchemaOnlyCreatesTables() throws Exception {
        String sql = schema();
        Matcher tables = Pattern.compile("(?m)^CREATE TABLE `(\\w+)`").matcher(sql);
        int count = 0;
        while (tables.find()) {
            count++;
        }
        assertEquals(38, count, "V1 是已发布的初始表结构，不能增删表；表结构变更请新增版本文件");
        assertFalse(Pattern.compile("(?m)^(INSERT|UPDATE|DELETE|DROP|ALTER|USE|CREATE DATABASE)\\b").matcher(sql).find(),
                "V1 只应包含建表语句");
        assertFalse(sql.contains("AUTO_INCREMENT="), "V1 不应带自增计数（那是数据，不是结构）");
    }

    @Test
    void everyTableDeclaresTheProjectCollation() throws Exception {
        // 建表必须显式写排序规则，不能依赖 MySQL 默认值（MySQL 8 默认 utf8mb4_0900_ai_ci，混用后关联会报排序规则冲突）
        Pattern createTable = Pattern.compile("(?s)CREATE TABLE `(\\w+)`[^;]*;");
        for (Map.Entry<Integer, Resource> entry : migrations().entrySet()) {
            Matcher tables = createTable.matcher(read(entry.getValue()));
            while (tables.find()) {
                assertTrue(tables.group().contains("COLLATE=utf8mb4_unicode_ci"),
                        entry.getValue().getFilename() + " 里的表 " + tables.group(1)
                                + " 需要显式写 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci");
            }
        }
    }

    @Test
    void initialSchemaHasTheRequiredColumns() throws Exception {
        String buildJob = createTable("build_job");
        assertTrue(buildJob.contains("`build_node_id` bigint DEFAULT NULL"), "从中间步骤重新运行要记住构建节点");
        assertTrue(buildJob.contains("`retry_count` int NOT NULL DEFAULT '0'"));
        assertTrue(buildJob.contains("`superseded_at` datetime DEFAULT NULL"));
        assertTrue(createTable("build_job_stage").contains("`output_data` text"));

        String deployTask = createTable("deploy_task");
        assertTrue(deployTask.contains("`frontend_pipeline_template_id` bigint DEFAULT NULL"), "前端 CD 模版列必须可空");
        assertTrue(deployTask.contains("`rollback_of_task_id` bigint DEFAULT NULL"));

        String identity = createTable("user_external_identity");
        assertTrue(identity.contains("`subject` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL"),
                "外部用户 ID 区分大小写；OIDC 的 sub 最长 255");
        assertTrue(identity.contains("UNIQUE KEY `uk_user_external_identity_subject` (`provider`,`subject`)"));
        assertTrue(identity.contains("UNIQUE KEY `uk_user_external_identity_user_provider` (`user_id`,`provider`)"));

        String status = createTable("user_external_status");
        assertTrue(status.contains("UNIQUE KEY `uk_user_external_status_user_provider` (`user_id`,`provider`)"),
                "每个用户每种登录方式一条核对状态");
        assertFalse(status.contains("飞书") || status.contains("企业微信") || status.contains("钉钉")
                || status.toLowerCase().contains("feishu"), "核心表结构不出现具体的企业版登录方式");

        assertTrue(createTable("user").contains("`credential_version` int NOT NULL DEFAULT '0'"));
        createTable("notify_channel");

        String node = createTable("build_node");
        assertTrue(node.contains("`credential_id` bigint DEFAULT NULL"), "节点可以关联凭据");
        assertTrue(node.contains("KEY `idx_build_node_credential_id` (`credential_id`)"));
        String taskOrder = createTable("pipeline_task_order");
        assertTrue(taskOrder.contains("UNIQUE KEY `uk_task_order_user_anchor` (`user_id`,`anchor_job_id`)"), "任务顺序每人一份");
    }

    /** 留空表示「按默认行为」的列必须可空：镜像命名空间、默认副本数、拉镜像 Secret 名、构建产物、副本数 */
    @Test
    void optionalSettingsAreNullable() throws Exception {
        String env = createTable("env");
        assertColumn(env, "image_namespace", "varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL");
        assertColumn(env, "default_replicas", "int DEFAULT NULL");
        assertColumn(env, "image_pull_secret", "varchar(253) COLLATE utf8mb4_unicode_ci DEFAULT NULL");
        assertColumn(createTable("service"), "artifact_path", "varchar(300) COLLATE utf8mb4_unicode_ci DEFAULT NULL");
        String buildJob = createTable("build_job");
        assertColumn(buildJob, "replicas", "int DEFAULT NULL");
        assertColumn(buildJob, "applied_replicas", "int DEFAULT NULL");
        assertColumn(createTable("pipeline"), "notify_config", "text COLLATE utf8mb4_unicode_ci COMMENT");
    }

    private static void assertColumn(String createTable, String column, String definition) {
        assertTrue(createTable.contains("\n  `" + column + "` " + definition), column + " 应为 " + definition + "：\n" + createTable);
    }

    /** 群通知默认不 @ 人、按项目和环境自动发 */
    @Test
    void notifyChannelDefaultsToNoMentionAndAutoSend() throws Exception {
        String channel = createTable("notify_channel");
        assertColumn(channel, "mention_trigger", "varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'none'");
        assertColumn(channel, "auto_send", "tinyint NOT NULL DEFAULT '1'");
        assertTrue(createTable("approval_notify_message").contains("KEY `idx_approval_notify_message_record` (`record_id`)"));
    }

    @Test
    void loginProviderIsUniqueByTypeAndCodeAndDisabledByDefault() throws Exception {
        String provider = createTable("login_provider");
        assertTrue(Pattern.compile("UNIQUE KEY `uk_login_provider_code` \\(`type`,\\s*`code`\\)").matcher(provider).find(), provider);
        assertColumn(provider, "enabled", "tinyint NOT NULL DEFAULT '0'");
    }

    @Test
    void configCenterTablesHaveTheirKeys() throws Exception {
        assertTrue(createTable("config_center_env_mapping").contains("UNIQUE KEY `uk_cc_env` (`component_id`,`env_id`)"));
        assertTrue(createTable("deploy_task_config_change").contains("KEY `idx_dtcc_task` (`task_id`)"));
    }

    // ---------- V2 默认数据 ----------

    @Test
    void defaultDataContainsOnlyProductDefaults() throws Exception {
        Set<String> allowed = new HashSet<>(Arrays.asList("role", "permission", "role_permission",
                "user", "user_role", "pipeline_step_def", "pipeline_template", "pipeline"));
        Matcher inserts = INSERT_TABLE.matcher(seed());
        Set<String> actual = new HashSet<>();
        while (inserts.find()) {
            actual.add(inserts.group(1));
        }
        assertEquals(allowed, actual, "V2 只带产品默认数据，不能混入集群/环境/节点/服务/凭据等环境相关的表");
        // 唯一的例外：固定 role_permission 的自增起点，和合并迁移文件之前的库一致
        String sql = seed().replace("ALTER TABLE `role_permission` AUTO_INCREMENT = 168;", "");
        assertFalse(Pattern.compile("(?m)^(UPDATE|DELETE|DROP|ALTER|CREATE)\\b").matcher(sql).find(), "V2 只应包含 INSERT");
    }

    @Test
    void defaultDataHasExactlyOneAccountWithoutLegacyHash() throws Exception {
        String sql = seed();
        Matcher users = Pattern.compile("(?m)^INSERT INTO `user` .* VALUES \\(\\d+,'([^']*)','([^']*)'").matcher(sql);
        List<String> names = new ArrayList<>();
        while (users.find()) {
            names.add(users.group(1));
            assertTrue(users.group(2).startsWith("$2"), "初始账号的密码必须是 BCrypt 哈希");
        }
        assertEquals(Arrays.asList("admin"), names, "默认数据里只能有初始管理员一个账号");
        assertFalse(Pattern.compile("'[0-9a-f]{32}'").matcher(sql).find(), "不应出现 MD5 形态的值");
        assertFalse(sql.contains("enc:v1:"), "不应带任何加密凭据");
    }

    @Test
    void presetRolesHaveTheAgreedPermissions() throws Exception {
        Map<String, Set<String>> grants = grantsByRole();
        assertEquals(codes("ADMIN", "DEVELOPER", "APPROVER", "VIEWER", "DevOps", "RELEASE_MANAGER", "TESTER", "AUDITOR"),
                new TreeSet<>(idToCode("role", Pattern.compile("^(\\d+)," + QUOTED + "," + QUOTED + ","), 3).values()));
        assertTrue(grants.get("ADMIN").contains("*"), "管理员要有通配权限 *");
        assertEquals(viewPlus("pipeline:run", "pipeline:run:prod", "pipeline:rollback",
                "deploy:create", "deploy:approve", "deploy:unlock"), grants.get("RELEASE_MANAGER"), "上线负责人");
        assertEquals(viewPlus("pipeline:run", "pipeline:rollback:nonprod"), grants.get("TESTER"), "测试");
        assertEquals(viewPlus("audit:view"), grants.get("AUDITOR"), "审计员");
        assertEquals(viewPlus("pipeline:run", "pipeline:edit", "pipeline:delete", "pipeline:rollback", "pipeline:run:prod",
                "deploy:create", "deploy:unlock", "service:manage", "env:manage", "cluster:manage", "node:manage",
                "pipeline_config:manage", "credential:manage", "audit:view", "deploy:config"), grants.get("DevOps"), "运维");
        // 修改配置中心配置能看到配置原文，默认只给管理员和运维
        Set<String> configRoles = new TreeSet<>();
        grants.forEach((role, perms) -> {
            if (perms.contains("deploy:config")) {
                configRoles.add(role);
            }
        });
        assertEquals(codes("ADMIN", "DevOps"), configRoles, "deploy:config 默认授予的角色");
    }

    /** 内置 Deployment 模版和渲染步骤里缓存的内容：副本数、拉镜像 Secret 名用平台变量，不写死 */
    @Test
    void builtinDeploymentsUsePlatformVariables() throws Exception {
        List<String> contents = new ArrayList<>();
        for (String row : rows("pipeline_template")) {
            if (row.contains(",'deployment',")) {
                contents.add(row);
            }
        }
        for (String row : rows("pipeline_step_def")) {
            if (row.contains(",'render_template',")) {
                contents.add(row);
            }
        }
        assertEquals(4, contents.size(), "前后端各一份 Deployment 模版、一个渲染步骤");
        for (String content : contents) {
            assertTrue(content.contains("replicas: ${replicas}"), content);
            assertTrue(content.contains("- name: ${imagePullSecret}"), content);
            assertFalse(Pattern.compile("replicas: \\d").matcher(content).find(), "副本数不能写死");
            assertFalse(content.contains("harbor-registry-secret"), "Secret 名不能写死");
        }
    }

    /** 内置「后端构建」只执行 mvn，jar 由平台按服务的「构建产物」收集，不在命令里按大小挑 */
    @Test
    void builtinBackendBuildLetsThePlatformCollectTheArtifact() throws Exception {
        String build = rows("pipeline_step_def").stream().filter(row -> row.startsWith("2,'后端构建',")).findFirst().orElseThrow();
        assertTrue(build.contains("\\\"collectArtifact\\\": \\\"target/app.jar\\\""), build);
        assertFalse(build.contains("sort -nr"), "不再按大小挑 jar");
    }

    @Test
    void permissionWordingNoLongerSaysCommercialEdition() throws Exception {
        for (String row : rows("permission")) {
            assertFalse(row.contains("商业版"), "权限名称、描述不应再出现「商业版」: " + row);
        }
    }

    @Test
    void defaultStepsWaitAtMostTenMinutes() throws Exception {
        Pattern step = Pattern.compile("^(\\d+)," + QUOTED + ",'(\\w+)','\\w+'," + QUOTED + "," + QUOTED + ",(\\d+),");
        int count = 0;
        for (String row : rows("pipeline_step_def")) {
            Matcher m = step.matcher(row);
            assertTrue(m.find(), "步骤行格式不符: " + row.substring(0, Math.min(80, row.length())));
            count++;
            int timeout = Integer.parseInt(m.group(6));
            assertTrue(timeout <= 600, m.group(2) + " 默认超时 " + timeout + " 秒太长");
            if (m.group(2).equals("后端构建")) {
                assertEquals(600, timeout);
            }
            if (m.group(2).endsWith("镜像制作")) {
                assertEquals(300, timeout, m.group(2));
            }
        }
        assertEquals(13, count);
    }

    @Test
    void defaultTemplatesHaveShortNames() throws Exception {
        Set<String> names = new TreeSet<>(idToCode("pipeline_template", Pattern.compile("^(\\d+)," + QUOTED + ","), 2).values());
        assertEquals(codes("后端 Dockerfile 模版", "后端 Deployment 模版", "后端 Service 模版",
                "前端 Dockerfile 模版", "前端 Deployment 模版", "前端 Service 模版"), names);
        for (String row : rows("pipeline_template")) {
            Matcher m = Pattern.compile("^\\d+," + QUOTED + ",'\\w+'," + QUOTED).matcher(row);
            assertTrue(m.find());
            assertFalse(m.group(2).startsWith("通用"), "模版描述开头不再带「通用」: " + m.group(2));
        }
    }

    @Test
    void defaultPipelinesAreNotBoundToNodesAndNotDuplicated() throws Exception {
        List<String> names = new ArrayList<>();
        for (String row : rows("pipeline")) {
            // 列顺序固定为 ...,build_node_ids,deploy_node_id,status,create_time,update_time
            assertTrue(row.matches("(?s).*,NULL,NULL,\\d+,'[^']*','[^']*'$"),
                    "默认流水线不能绑定具体的构建/部署节点（新环境里这些节点不存在）");
            Matcher m = Pattern.compile("^\\d+," + QUOTED).matcher(row);
            assertTrue(m.find());
            names.add(m.group(1));
        }
        assertEquals(Arrays.asList("backend-pipeline", "deploy-pipeline", "lib-pipeline", "frontend-pipeline"), names,
                "默认流水线 4 条；与 backend-pipeline 完全相同的 service-pipeline 已去掉");
    }

    // ---------- V3 集群连接方式 ----------

    /** 已有集群升级后保持「未设置」：两列可空、没有默认值，迁移也不改已有数据 */
    @Test
    void clusterConnectModeColumnsAreNullableAndLeaveExistingRowsUnset() throws Exception {
        assertTrue(migrations().containsKey(3), "缺少 V3 迁移");
        String sql = read(migrations().get(3));
        assertTrue(Pattern.compile("ADD COLUMN `connect_mode` varchar\\(20\\)[^,]* DEFAULT NULL").matcher(sql).find(), sql);
        assertTrue(Pattern.compile("ADD COLUMN `proxy_node_id` bigint DEFAULT NULL").matcher(sql).find(), sql);
        assertFalse(sql.contains("UPDATE "), sql);
    }
}
