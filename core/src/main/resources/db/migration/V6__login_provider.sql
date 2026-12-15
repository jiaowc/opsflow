-- V6：外部登录身份源（OIDC，企业版另有 SAML）；外部用户 ID 放宽到 255。
-- 只建表、放宽字段长度，不改已有数据。社区版、企业版共用（社区版没有 SAML 时表里只有 OIDC）。

CREATE TABLE `login_provider` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `type` varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '协议：oidc / saml',
  `code` varchar(24) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '标识：小写字母、数字和 -，用于回调地址和 user_external_identity.provider（type:code）',
  `name` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '登录页显示名',
  `enabled` tinyint NOT NULL DEFAULT '0' COMMENT '1-启用 0-停用',
  `sort_order` int NOT NULL DEFAULT '0' COMMENT '登录页顺序，越小越靠前',
  `config` text COLLATE utf8mb4_unicode_ci COMMENT 'JSON 配置；client secret 等字段单独加密存储',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_login_provider_code` (`type`, `code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='外部登录身份源';

-- OIDC 的 sub 规范上限 255 个 ASCII 字符；唯一键 (provider, subject) 放宽后最长 (32+255)*4=1148 字节，低于 InnoDB 上限
ALTER TABLE `user_external_identity`
  MODIFY `subject` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '该登录方式下的用户 ID（区分大小写、精确匹配，写入前去掉首尾空白）';
