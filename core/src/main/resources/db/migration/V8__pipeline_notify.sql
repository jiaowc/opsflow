-- V8：流水线模版的「结果通知」（选哪些通知机器人、什么时候发）；通知机器人是否自动发送。
--
-- 只加列，不改已有数据：已有的群通知 auto_send 都是 1，升级后照旧按项目、环境自动发。
-- 回退：换回旧镜像即可，新列留着不影响。新建的机器人 on_success / on_failure 都存 0，旧版本不会拿它们自动发结果。

ALTER TABLE `pipeline`
  ADD COLUMN `notify_config` text COLLATE utf8mb4_unicode_ci COMMENT '结果通知（JSON：机器人、成功 / 失败时是否发、失败时是否 @ 构建人）；为空表示没设置' AFTER `deploy_node_id`;

ALTER TABLE `notify_channel`
  ADD COLUMN `auto_send` tinyint NOT NULL DEFAULT '1' COMMENT '自动发送：1-按项目、环境自动匹配 0-只发流水线模版里选了它的' AFTER `mention_trigger`;
