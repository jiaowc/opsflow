-- 环境的「镜像命名空间」（Harbor 项目）
--
-- 镜像地址原来固定为 仓库/<K8s 命名空间>/<服务标识>:<tag>，Harbor 项目只能和 K8s 命名空间同名。
-- env.image_namespace 填了就用它，为空时和以前一样用 K8s 命名空间（再没有用环境名称）。
--
-- 只加列，已有环境都为空，镜像地址不变。回退：换回旧镜像即可，新列留着不影响（旧版本按 K8s 命名空间拼地址）。

ALTER TABLE `env`
  ADD COLUMN `image_namespace` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '镜像命名空间（Harbor 项目），为空时用 K8s 命名空间' AFTER `k8s_namespace`;
