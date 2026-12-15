-- 配置中心（企业版功能，表由 core 的迁移建立，社区版不读写）
--
-- 1. config_center_env_mapping：配置中心组件 + OpsFlow 环境 → 配置中心里的位置
-- 2. deploy_task_config_change：上线任务里的配置变更项
-- 3. 权限码 deploy:config（编辑上线任务里的配置变更项、查看原文），默认授给管理员（ADMIN）和运维（DevOps）角色，按角色代码关联
--
-- 只加表和权限码，不改已有表。回退：换回旧镜像即可，两张新表留着不影响；
-- 要删见 docs/UPGRADE.md 的说明，由使用者自己执行。

CREATE TABLE `config_center_env_mapping` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `component_id` bigint NOT NULL COMMENT '配置中心组件（component.type = nacos/apollo）',
  `env_id` bigint NOT NULL COMMENT 'OpsFlow 环境',
  `nacos_namespace` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'Nacos namespaceId，public 为空串',
  `nacos_group` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'Nacos 默认分组',
  `apollo_env` varchar(32) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'Apollo 环境，如 PRO',
  `apollo_cluster` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'Apollo 集群，默认 default',
  `apollo_released_by` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'Apollo 发布人：环境开启发布锁时填写，需与组件操作人不同；为空用操作人',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_cc_env` (`component_id`,`env_id`),
  KEY `idx_cc_env_env` (`env_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='配置中心环境映射';

CREATE TABLE `deploy_task_config_change` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `task_id` bigint NOT NULL COMMENT '上线任务',
  `seq` int NOT NULL DEFAULT '0' COMMENT '同阶段内的执行顺序',
  `stage` varchar(10) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'before' COMMENT '执行阶段：before 部署前 / after 部署后',
  `component_id` bigint NOT NULL COMMENT '配置中心组件',
  `env_id` bigint NOT NULL COMMENT 'OpsFlow 环境',
  `target` varchar(500) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'JSON：Nacos {group,dataId}；Apollo {appId,namespace}',
  `format` varchar(20) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'properties/yaml/json/text/xml 等',
  `change_mode` varchar(10) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'replace' COMMENT '修改方式：replace 整份替换 / keys 按配置项 / restore 回滚任务里恢复为上线前内容',
  `new_content` mediumtext COLLATE utf8mb4_unicode_ci COMMENT '新内容、按配置项修改的 JSON，或恢复项要恢复成的备份 JSON（加密）',
  `base_md5` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '锁定时线上内容 md5',
  `base_ref` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '锁定时的版本标识：Apollo releaseId / Nacos 历史 nid',
  `base_content` mediumtext COLLATE utf8mb4_unicode_ci COMMENT '锁定时线上内容，用于审批时看差异（加密）',
  `before_content` mediumtext COLLATE utf8mb4_unicode_ci COMMENT '执行前线上内容备份（加密）',
  `after_md5` varchar(64) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '执行后内容 md5',
  `status` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'pending' COMMENT '执行结果：pending/running/success/failed/skipped（回滚结果见 rollback_status）',
  `error_message` varchar(1000) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '失败原因',
  `restore_of_change_id` bigint DEFAULT NULL COMMENT '回滚任务里「恢复配置」项：指向原任务的配置变更项',
  `restore_force` tinyint NOT NULL DEFAULT '0' COMMENT '恢复项：线上已不是原任务写入的内容时仍覆盖',
  `executed_by` varchar(100) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '执行人用户名',
  `executed_at` datetime DEFAULT NULL COMMENT '开始执行时间',
  `finished_at` datetime DEFAULT NULL COMMENT '执行结束时间（成功或失败）',
  `rollback_status` varchar(20) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '任务内回滚：NULL 未回滚 / running / success / failed',
  `rollback_error` varchar(1000) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '回滚失败原因',
  `rolled_back_by` varchar(100) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '最近一次回滚的操作人',
  `rolled_back_at` datetime DEFAULT NULL COMMENT '最近一次回滚的结束时间',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_dtcc_task` (`task_id`),
  KEY `idx_dtcc_component` (`component_id`),
  KEY `idx_dtcc_restore_of` (`restore_of_change_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='上线任务配置变更项';

-- 权限码：已有库里可能自建过权限，id 由自增分配，不写死；角色按 code 关联
INSERT INTO `permission` (`name`, `code`, `description`, `parent_id`, `status`, `create_time`, `update_time`)
SELECT '修改配置中心配置', 'deploy:config', '在上线任务里添加、编辑配置中心的配置变更项并查看配置原文（企业版）', NULL, 1, NOW(), NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `permission` WHERE `code` = 'deploy:config');

INSERT INTO `role_permission` (`role_id`, `permission_id`, `create_time`)
SELECT r.`id`, p.`id`, NOW()
FROM `role` r JOIN `permission` p ON p.`code` = 'deploy:config'
WHERE r.`code` IN ('ADMIN', 'DevOps')
  AND NOT EXISTS (SELECT 1 FROM `role_permission` rp WHERE rp.`role_id` = r.`id` AND rp.`permission_id` = p.`id`);
