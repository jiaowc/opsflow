# 升级说明

升级步骤见 [部署文档「升级」](deployment/DEPLOYMENT.md#升级)：备份数据库和 `./data` → 换新版本 → 启动时自动迁移。本文只列**行为和接口的变化**。

## 1.3.0（2026-12-18）

- **社区版 Release 新增离线安装包**（只加发布产物，不改程序、接口、配置和数据库）：每个版本的 Release 多 4 个包（各带 `.sha256`），镜像打在包里，内网服务器不用访问镜像仓库：
  - `opsflow-offline-<版本>-linux-<amd64|arm64>.tar.gz`：Docker Compose 单机，自带 MySQL 镜像，`install.sh` 安装到 `/opt/opsflow`，`upgrade.sh` 升级（先自动备份）、`rollback.sh` 回退。
  - `opsflow-offline-docker-<版本>-linux-<amd64|arm64>.tar.gz`：docker 单服务，连自己的 MySQL，`opsflow-docker.sh install` 导入镜像并启动。
  - 包里的程序镜像就是 `ghcr.io/jiaowc/opsflow:<版本>`，标签不变。用法见 [部署文档「离线安装包」](deployment/DEPLOYMENT.md#离线安装包内网)。
  - 离线包的 Compose 单机和原来的 `opsflow-compose-<版本>.tar.gz` 是两套安装方式（目录、版本变量、数据库卷都不同），升级步骤不通用；已用 `opsflow-compose` 部署的继续用它升级即可，不需要改。
  - 打包脚本和安装模板从企业版移到公开仓库（`scripts/release/package-offline.sh`、`deploy/offline/`），企业版离线包的内容和命令行不变。

## 1.2.2（2026-12-18）

- **工作台去掉「最近失败」卡片**（社区版、企业版，只改前端）：第三排只剩「运行中」，占满整行；失败的构建可以点「今日失败」指标卡到流水线页查看。接口 `GET /api/statistics/overview` 照常返回 `recentFailures`（企业版照常往里追加失败的上线任务），扩展点 `StatisticsContributor` 不变。删除文案键 `statistics.card.recentFailures`、`statistics.failures.*`、`statistics.time.*` 和样式 `.overview-failure-*`。回退：换回旧版本即可。
- **代码扫描不再把上一次的结果当成本次的**（社区版、企业版；不改接口、配置和数据库）：工作目录跨构建保留，原来扫描失败或没有扫描时会读到上一次留下的 `report-task.txt`，卡片显示上一次分析的项目和「在 SonarQube 中查看」链接。现在执行扫描命令前，先在工作目录里删掉 `target/sonar/`、`build/sonar/`、`.scannerwork/` 下的 `report-task.txt`（只删这三个文件，扫描成功时扫描器会重新生成）。门禁未通过时，链接仍从本次输出里取。回退：换回旧版本即可。
- **代码扫描失败时给出排查方向，门禁未通过时列出未通过的条件**（社区版、企业版；不改接口、配置和数据库）：
  - 扫描失败、没拿到门禁结果时，卡片按扫描输出显示具体原因（连不上 SonarQube、Token 无效或没有分析权限、构建节点没有扫描器、找不到 sonar 插件、JDK 版本太低），错误信息末尾附中文排查提示；配了 Token 仍被拒时说明扫描器提示里的 `sonar.login` 是旧参数名。
  - 门禁未通过时，平台在**构建节点**上用 `curl` 读取本次未通过的条件，卡片悬停提示和日志弹窗显示。构建节点没有 curl 或读不到时跳过，不影响结果。项目只取本次扫描输出里的链接，不用工作目录里可能是上一次留下的 `report-task.txt`。
  - 阶段结果新增两个键：`reason`、`gateConditions`（列表），旧构建记录没有这两个键，显示不变。
  - 回退：换回旧版本即可。
- **文档：「在 SonarQube 中查看」链接打不开时的处理**（只改文档）：USAGE 3.2、6.1 节补充说明，组件地址是浏览器打不开的内网地址（如 `host.docker.internal`）时，在 SonarQube「配置 → 通用 → Server base URL」填浏览器能访问的地址。功能和配置没有变化。

## 1.2.1（2026-12-18）

- **构建历史阶段条显示「已跳过」**（社区版、企业版，只改前端显示）：状态为 SKIPPED 的阶段（如流水线回滚、上线任务回滚时跳过的测试和代码扫描步骤）原来和从没执行的阶段一样是空白虚线段、悬停提示「未执行」；现在仍是虚线框，段内显示「阶段名 · 已跳过」（英文 Skipped），悬停提示「已跳过」。耗时照旧不计入阶段合计和最慢阶段。新增文案键 `pipeline.stage.tone.skipped`、样式 `.pipeline-stage-seg.is-skipped`。回退换回旧版本即可。
- **社区版「我的消息」页不再提审批**（只改前端）：社区版没有审批功能，页面说明改为「流水线结果等通知。…」，空状态改为「还没有消息。流水线运行结束时会通知你」，类型筛选去掉「审批」，英文同步。
  - 新增前端扩展点 `registerInboxMessageType(msgType, labelKey)`（见 DEVELOPMENT「前端扩展点：站内信类型」）；没登记的类型在列表里按原值显示。
  - 文案键 `inbox.type.approval` 从核心移到企业版审批扩展；`inbox.page.subtitle`、`inbox.emptyAll` 改了内容（中英文）。
  - 回退：换回旧版本即可。
- **代码扫描步骤的阶段只能选 CI**（社区版、企业版，只改前端交互）：步骤定义表单里类型选「代码扫描」或编辑已有的代码扫描步骤时，阶段下拉的「CD（部署）」变为不可选，阶段自动设为 CI；换成其他类型后恢复可选。原来能选 CD，只在下拉下方提示、保存时拦下；这两层兜底和后端校验都保留。回退换回旧版本即可。
- **步骤定义必填提示的用词**（社区版、企业版，只改文案）：下拉类字段（组件、模版、普通下拉）必填却没选时，提示由「请填写 …」改为「请选择 …」（英文 Please select …），例如代码扫描不选 SonarQube 组件时提示「请选择 SonarQube 组件」；文本字段仍是「请填写 …」。新增文案键 `stepdef.msg.fieldSelectRequired`。只改前端，回退换回旧版本即可。

## 1.2.0（2026-12-17）

- **站内信「我的消息」页和自动清理已读站内信**（社区版、企业版，不涉及数据库变化）：铃铛下拉底部「查看全部」进入「我的消息」页，可以筛选、分页、批量标为已读、批量删除、清空已读，见 [使用文档「站内信」](USAGE.md#85-站内信)。新增接口 `GET /api/inbox/page`、`POST /api/inbox/read`、`POST /api/inbox/delete`、`POST /api/inbox/clear-read`，只作用于当前用户自己的消息；已有的 `/api/inbox/list`、`/unread-count`、`/{id}/read`、`/read-all` 不变。
  - **新配置 `opsflow.retention.inbox-read-days`，默认 180**：每天的保留策略清理会删除标为已读超过这么多天的站内信，未读消息不会被自动删除。**升级后第一次清理（默认当天 03:30）就会删掉 180 天前已读的站内信**，不想删就在 `application.yml` 的 `opsflow.retention` 下设 `inbox-read-days: 0`（或环境变量 `OPSFLOW_RETENTION_INBOX_READ_DAYS=0`）后重启。`opsflow.retention.enabled: false` 时同样不清理。
  - `POST /api/system/retention`（含 `dryRun=true` 预览）的返回新增 `inboxReadDays`、`deletedInboxMessages` 两个键（只增不改）。
  - **回退**：换回旧版本即可，不需要处理数据；已被清理或在页面上删除的站内信不能恢复。

## 1.1.0（2026-12-17）

- **新增流水线步骤「测试」（`test`）和「代码扫描」（`code_scan`）**（社区版、企业版）：测试步骤可放在 CI 阶段跑单元测试，也可放在 CD 阶段跑部署后的接口 / 冒烟测试，可读取 JUnit XML 报告；代码扫描步骤对接新的组件类型「SonarQube」，默认等待质量门禁，Token 经环境变量 `SONAR_TOKEN` 传入，不进日志。结果存在已有的阶段输出（`build_job_stage.output_data` 的 `report.*` 键）里，**不涉及数据库变化**，默认流水线不变。用法见 [使用文档「测试与代码扫描」](USAGE.md#测试与代码扫描)。
  - 接口：流水线阶段（`PipelineStageDTO`）和阶段日志接口 `GET /api/pipeline-run/{jobId}/stage/{stageId}/log` 新增字段 `stepType`、`report`（只增不改）；组件「检测」支持 SonarQube；`GET /api/component/options` 的权限在原来的 `credential:manage`、`service:view`、`service:manage` 之外，增加 `pipeline_config:manage`（满足其一即可）。
  - 回滚时测试和代码扫描步骤显示为「已跳过」。
  - **回退**：回退到旧版本前，先从流水线模版里移除这两种步骤，否则旧版本运行到这一步会报「不支持步骤类型: test」；类型为 SonarQube 的组件在旧版本里「检测」会提示暂不支持，不影响其他功能。已保存的阶段结果旧版本不显示，数据不用处理。
- **镜像里运行用户 `opsflow` 的 uid/gid 固定下来**（社区版、企业版，只影响镜像构建，行为不变）：程序镜像固定为 999，all-in-one 体验镜像固定为 998（999 已被内置 MySQL 的 `mysql` 用户占用）。以前由 `useradd -r` 自动分配，1.0.0 镜像里分到的正好是这两个值，所以已有数据卷的属主不用改；固定后换基础镜像也不会变。在 Kubernetes 等环境以非 root 运行时，可以按这个值设置 `runAsUser` / `fsGroup`。
  - **回退**：不需要处理，换回旧镜像即可（uid/gid 相同）。
- **新增 Kubernetes 部署方式：Helm chart**（社区版、企业版，新增部署方式，不影响已有的 jar 包、docker 单服务、docker-compose 一体和体验镜像）：源码在 `deploy/helm/opsflow`，发版时推送到 `oci://ghcr.io/jiaowc/charts/opsflow`，同一个 chart 包 `opsflow-<版本>.tgz` 也附在 Release 上；chart 版本号与程序版本一致。单副本、`Recreate` 更新，默认连外部 MySQL（内置 MySQL 只用于测试），凭据加密主密钥必须事先建成 Secret（`secretKey.existingSecret`），默认以 uid/gid 999 非 root 运行。安装、从 Docker Compose 迁移和升级见 [部署文档「Kubernetes（Helm）」](deployment/DEPLOYMENT.md#kuberneteshelm)。不涉及数据库变化。
  - **回退**：不使用 chart 即可；已用 chart 部署的，`helm rollback` 回到上一个 revision，或换回其他部署方式（库结构相同）。

## 1.0.0（2026-12-15）

OpsFlow 的第一个版本。之后每个版本的行为、配置和接口变化都记在这里；不兼容的改动会写明迁移和回退方法。

- 空库启动时自动执行数据库迁移 V1～V8：建表（`V1__initial_schema.sql`）、写入默认数据（`V2__default_data.sql`），以及之后各项功能加的表和列；也可以先用 `scripts/database/migrate.sh` 单独执行。
- 有业务表但没有迁移记录的库会拒绝启动，提示用空库全新安装。
- 部署方式：jar 包、docker 单服务（连外部 MySQL）、docker-compose 一体（MySQL + 程序）三种部署包随 GitHub Release 发布，另有单容器体验镜像。jar 包和 docker 单服务的配置文件在部署目录的 `config/application.yml`，启停脚本 `start` 前会检查配置文件和 `data/`、`logs/` 目录。docker 单服务的 `opsflow-docker.sh` 另有 `load`（导入部署目录 `images/` 里 `docker save` 导出的镜像，服务器不能访问镜像仓库时用）和 `install`（先 `load` 再 `start`）。见 [部署文档](deployment/DEPLOYMENT.md)。
