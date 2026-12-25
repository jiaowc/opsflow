# 升级说明

升级步骤见 [部署文档「升级」](deployment/DEPLOYMENT.md#升级)：备份数据库和 `./data` → 换新版本 → 启动时自动迁移。本文按版本列**行为、配置和接口的变化**，不兼容的改动会写明迁移和回退方法。

## 1.1.0（2026-12-25）

集群可以由 OpsFlow 直连，连不通时才需要代理节点；另修复 1 个问题。有 1 个数据库迁移（V3，只加两个可空列），启动时自动执行。已有集群和流水线升级后照原样工作；**用脚本调用 `POST /api/cluster/create` 建集群、或使用「OpsFlow 本机」执行方式的，请先看下面的行为变化**。

- **修复：新建时选「只保存不运行」的流水线任务，运行前改了分支 / Tag，第一次运行仍拉取创建时的版本**（社区版、企业版；手动运行和推送触发都受影响）。现在第一次运行按任务当前配置的分支 / Tag（及类型）执行，和之后的运行一致。不改接口、配置和数据库；已经运行过的记录不受影响。回退：换回旧版本即可。
- **集群可以设置连接方式，新建的集群默认直连，不再需要部署节点**（社区版、企业版）。三种取值：直连（在 OpsFlow 所在机器执行 kubectl）、通过代理节点（在选定的部署节点上执行）、未设置。对部署、部署检查、回滚、「运行实例」、列表显示和运行前检查都生效，用法见 [使用文档 3.4](USAGE.md#34-集群管理与环境配置)。
  - **已有集群保持原样**：升级后是「未设置」，仍用流水线模版上的部署节点，要改时在集群管理里编辑。
  - **接口行为变化**：`POST /api/cluster/create` 不带 `connectMode` 时按直连（`direct`）保存。用脚本建集群、又需要走部署节点的，加上 `"connectMode": "proxy"` 和 `proxyNodeId`。修改接口不带 `connectMode` 时保持原值。集群接口的返回新增 `connectMode`、`proxyNodeId`、`proxyNodeName`。`GET /api/node/list` 增加允许 `cluster:manage` 权限访问，用来选代理节点。集群检测结果的 `summary` 由「代理: …」改为「执行位置: …」。
  - 直连要求 OpsFlow 所在机器有 kubectl、能访问集群地址。不支持「额外部署脚本」，也不支持会运行外部命令（`exec`、`auth-provider`）、引用本机文件（`tokenFile`、`client-certificate`、`client-key`、`certificate-authority`）或含不认识字段的 kubeconfig，这些情况用代理节点。证书写成文件路径的，可以用 `kubectl config view --raw --flatten` 生成内嵌证书的 kubeconfig；`tokenFile` 要改成 `token`。直连失败不会自动改走代理节点。
  - 官方镜像（程序镜像和体验镜像）内置 kubectl 1.37.4，官方支持 1.36～1.38 的集群，镜像解压后增大约 60 MB；jar 包方式要直连集群时，需在运行平台的机器上自行安装 kubectl。
  - **本机执行的检测和「运行实例」更严格**：集群检测选「OpsFlow 本机」、或流水线没选部署节点时查看运行实例，kubectl 不再继承 OpsFlow 的环境变量（包括 `HTTPS_PROXY`），也拒绝上面这些 kubeconfig；本机检测只用集群自己关联的 Kubeconfig 凭据，没有关联时检测不通过，不再改用最新一条 K8s 组件。
  - 被集群用作代理节点的节点不能删除。
  - 数据库：`V3__cluster_connect_mode.sql` 给 `cluster` 表加 `connect_mode`、`proxy_node_id` 两个可空列，启动时自动执行，不改已有数据。
  - **回退到 1.0.0**：换回旧版本即可，不用还原数据库。实测 1.0.0 之后、本改动之前的程序可以在加过列的库（MySQL 8.4）上正常启动和读写集群，启动日志有一条 `Schema ... has a version (3) that is newer than the latest available migration (2)` 告警，可忽略。旧版本不认识连接方式，部署只看流水线模版的部署节点，**回退前先给靠直连或代理节点部署的流水线补选部署节点**，否则部署步骤会失败。用下面的语句查还没选的模版（只含构建步骤的不用处理）：

    ```sql
    SELECT id, name, pipeline_type FROM pipeline WHERE deploy_node_id IS NULL;
    ```

## 1.0.0（2026-12-23）

OpsFlow 的第一个版本。

**主要能力**

- 流水线：拉代码、编译、测试、代码扫描（SonarQube）、构建和推送镜像、渲染模版、部署、检查部署状态；支持流水线模版、自定义步骤、从某一步重新运行、按历史镜像回滚、Git Webhook 自动构建。
- 环境和流水线任务可以设副本数，环境可以设拉镜像用的 Secret 名（模版变量 `${replicas}`、`${imagePullSecret}`）。
- 项目、服务、环境、集群、节点、凭据和组件管理；凭据加密存库。
- 本地账号、LDAP、RADIUS、OIDC 登录，两步验证，角色与权限；站内信、工作台统计、中英文界面。

用法见 [使用文档](USAGE.md)。

**运行要求**

- Java 17 或更高版本（jar 包方式；镜像里自带）。
- MySQL 8.4 或 8.0，推荐 8.4，字符集 `utf8mb4`。compose 包、离线安装包（Compose 单机）和体验镜像自带 MySQL 8.4。
- 部署方式：jar 包、docker 单服务、docker-compose 一体、离线安装包、Kubernetes（Helm），另有只用于体验的单容器镜像，见 [部署文档](deployment/DEPLOYMENT.md)。

**数据库**

- 用空库安装，启动时自动执行迁移：`V1__base_schema.sql` 建表，`V2__default_data.sql` 写入默认数据（角色权限、初始管理员、步骤定义、默认模版和流水线）。也可以先用 `scripts/database/migrate.sh` 单独执行。
- **由此前任何构建创建的库都不能直接使用**，启动时会被拒绝，要用空库全新安装。

**以后的升级方式**

- 升级前备份数据库和 `./data`（含凭据主密钥 `secret.key`），换新版本后启动，数据库自动迁移。
- 库结构只增不删：回退时换回原来的程序版本即可，不用改库；个别版本做不到的，会在该版本的说明里写明。
- 升级前先看本文里从当前版本到目标版本之间的各节。
