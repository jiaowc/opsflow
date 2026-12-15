# 升级说明

升级步骤见 [部署文档「升级」](deployment/DEPLOYMENT.md#升级)：备份数据库和 `./data` → 换新版本 → 启动时自动迁移。本文只列**行为和接口的变化**。

## 1.0.0（2026-12-15）

OpsFlow 的第一个版本。之后每个版本的行为、配置和接口变化都记在这里；不兼容的改动会写明迁移和回退方法。

- 空库启动时自动执行数据库迁移 V1～V8：建表（`V1__initial_schema.sql`）、写入默认数据（`V2__default_data.sql`），以及之后各项功能加的表和列；也可以先用 `scripts/database/migrate.sh` 单独执行。
- 有业务表但没有迁移记录的库会拒绝启动，提示用空库全新安装。
- 部署方式：jar 包、docker 单服务（连外部 MySQL）、docker-compose 一体（MySQL + 程序）三种部署包随 GitHub Release 发布，另有单容器体验镜像。jar 包和 docker 单服务的配置文件在部署目录的 `config/application.yml`，启停脚本 `start` 前会检查配置文件和 `data/`、`logs/` 目录。见 [部署文档](deployment/DEPLOYMENT.md)。
