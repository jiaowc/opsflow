-- V7：审批待办发到办公平台的消息记录；群通知的「@ 构建人」设置。
--
-- 只加表、加带默认值的列，不改已有数据：已有的群通知都是 none，升级后不会突然开始 @ 人。
-- 回退：换回旧镜像即可，新表和新列留着不影响。

CREATE TABLE `approval_notify_message` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `record_id` bigint NOT NULL COMMENT '审批记录 ID（approval_record.id）',
  `platform` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '发送时的办公平台标识',
  `username` varchar(100) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '收件人用户名',
  `external_id` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '收件人在该平台的用户 ID',
  `message_id` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '平台返回的消息 ID；发送失败时为空',
  `update_code` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新消息用的一次性更新码（部分平台才有），用完清空',
  `status` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '状态：sent 已发送 / closed 已更新为处理结果 / failed 发送失败',
  `error` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '失败原因',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_approval_notify_message_record` (`record_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='审批待办的办公平台消息';

ALTER TABLE `notify_channel`
  ADD COLUMN `mention_trigger` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'none' COMMENT '群消息里 @ 构建人：none 不 @ / failure 仅失败 / all 成功和失败' AFTER `env_scope`;
