-- 集群的连接方式：直连（OpsFlow 本机执行 kubectl）或通过代理节点。
-- 两列都可空，已有集群保持 NULL（未设置），部署仍用流水线模版上的部署节点。
ALTER TABLE `cluster`
  ADD COLUMN `connect_mode` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '连接方式：direct-直连 proxy-通过代理节点，空-未设置（沿用流水线部署节点）' AFTER `credential_id`,
  ADD COLUMN `proxy_node_id` bigint DEFAULT NULL COMMENT '代理节点ID（build_node.id），仅 connect_mode=proxy 时有值' AFTER `connect_mode`;
