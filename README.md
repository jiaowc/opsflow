# OpsFlow - DevOps 构建发布平台

OpsFlow 是一个开源的 CI/CD 平台：接入 Git 仓库、镜像仓库和 Kubernetes 集群后，通过流水线完成拉代码、编译、构建镜像、推送和部署，并提供阶段日志、回滚、权限管理和 Webhook 自动构建。

本仓库是 **社区版（Community）**，以 GNU AGPLv3 许可证开源。

📖 **使用文档**：[docs/USAGE.md](docs/USAGE.md)（初始化配置顺序、流水线任务、权限、Webhook、常见问题）

⬆️ **升级说明**：[docs/UPGRADE.md](docs/UPGRADE.md)（版本间的行为和接口变化，升级前必看）

## 功能特性

- **流水线**：原生 Pipeline，内置拉代码、编译、测试、代码扫描（SonarQube）、构建镜像、推送镜像、渲染模版、部署、检查部署状态、回滚等步骤；支持流水线模版和自定义步骤
- **构建与部署**：通过 SSH 接入构建节点和部署节点，构建 Docker 镜像推送到镜像仓库（Harbor、Docker Registry v2 兼容仓库），部署到 Kubernetes 集群
- **任务管理**：工作视图、作业列表、构建历史、阶段实时日志、重新构建
- **部署与回滚**：生产和非生产环境都可部署，按历史构建的镜像回滚（按权限码控制）
- **资源管理**：项目、服务、环境、集群、节点
- **凭据与集成**：凭据统一保存账号密码、Token、Kubeconfig、SSH 密钥（加密存库），供 Git、镜像仓库、K8s 等组件引用
- **自动构建**：Git Webhook 推送触发
- **账号与权限**：本地账号、LDAP / RADIUS 登录、OIDC 登录（Keycloak、Azure AD 等）、两步验证（TOTP 动态码 + 恢复码）、角色与权限（RBAC）、项目成员
- **其他**：站内信、工作台统计、中英文界面

## 版本说明

OpsFlow 采用 Open Core 模式：社区版提供完整可用的 CI/CD 核心，企业版在此基础上增加面向企业的管控能力。两个版本库结构相同，可以直接换镜像升级或回退，数据不动。

| 能力 | 社区版 | 企业版 |
| --- | :---: | :---: |
| 项目 / 服务 / 环境 / 集群 / 节点管理 | ✅ | ✅ |
| 凭据与集成：凭据、组件接入（Git / 镜像仓库 / K8s） | ✅ | ✅ |
| 流水线：构建、部署、日志、模版、自定义步骤 | ✅ | ✅ |
| 测试（单元测试、部署后测试）、代码扫描（SonarQube 质量门禁）步骤 | ✅ | ✅ |
| 生产与非生产环境的部署和回滚（按权限码控制） | ✅ | ✅ |
| Git Webhook 自动构建 | ✅ | ✅ |
| 本地账号、LDAP 登录、RADIUS 登录、OIDC 登录、角色权限（RBAC） | ✅ | ✅ |
| 两步验证（动态码 + 恢复码，可设为全员强制） | ✅ | ✅ |
| 站内信、工作台统计 | ✅ | ✅ |
| 上线任务与审批流程 | — | ✅ |
| 操作审计查询 | — | ✅ |
| 外部通知（飞书等） | — | ✅ |
| 单点登录（飞书、企业微信、钉钉） | — | ✅ |
| 企业品牌（Logo、名称） | — | ✅ |

说明：

- 社区版永久免费，不含 License 校验代码；企业版按期订阅，到期后回到社区版能力，数据和流水线保留。
- 企业版功能不在本仓库。完整边界见 [docs/licensing/OPEN_CORE_BOUNDARY.md](docs/licensing/OPEN_CORE_BOUNDARY.md)。
- 企业版咨询：<https://www.opslink.cn>

## 支持的版本

| 系列 | 首个版本 | 最新版本 | 状态 |
| --- | --- | --- | --- |
| 1.3 | 1.3.0（2026-12-18） | 1.3.0 | 维护中（当前版本） |
| 1.2 | 1.2.0（2026-12-17） | 1.2.2 | 不再维护，请升级到 1.3 |
| 1.1 | 1.1.0（2026-12-17） | 1.1.0 | 不再维护，请升级到 1.3 |
| 1.0 | 1.0.0（2026-12-15） | 1.0.0 | 不再维护，请升级到 1.3 |

- 只修 bug 升末位（1.0.1、1.0.2…），加新功能或有不兼容改动升中位（1.1.0）；只维护最新版本，旧版本发现的问题在新版本里修复，请升级到最新版本。
- 镜像标签：`1.3` 跟随 1.3 系列的最新修复版，`1.3.0` 固定不变，`latest` 是最新版本。正式环境用 `1.3` 或固定版本，选法见 [部署文档「镜像标签」](docs/deployment/DEPLOYMENT.md#镜像标签)。
- 各版本的变化见 [Releases](https://github.com/jiaowc/opsflow/releases) 和 [升级说明](docs/UPGRADE.md)；最新代码在 `main` 分支，各版本用 tag `vX.Y.Z` 标记。

## 技术栈

- **后端**：Spring Boot 2.7.18，JDK 17，MyBatis Plus
- **数据库**：MySQL 8.0，表结构由 Flyway 在启动时自动迁移
- **前端**：原生 HTML / JavaScript，随应用一起打包，无需单独构建
- **执行方式**：原生 Pipeline + SSH 远程节点
- **部署目标**：Docker + Kubernetes
- **镜像仓库**：Harbor、Docker Registry v2 兼容仓库（阿里云 ACR、腾讯云 TCR、Docker Hub、Nexus、GHCR、自建 registry:2 等），可指定一个默认仓库

## 项目结构

```
OpsFlow/
├── pom.xml          # 父 POM（多模块）
├── core/            # 全部业务代码（api/dao/service/web/integration）、mapper、静态页面、数据库迁移、测试；对外提供扩展点（com.opsflow.spi）
├── app/             # 启动类 + 打包配置，产物 app/target/opsflow.jar
├── config/          # 应用配置（只有 application.yml）
├── deploy/          # 部署脚本：jar 包、docker 单服务、docker-compose 一体
├── scripts/         # 发布打包、数据库、本地环境脚本
└── docs/            # 文档
```

模块划分、扩展点、流水线执行模型等见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)，本地开发见 [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)。

## 快速开始

### 体验：单镜像一条命令启动（内置 MySQL 与演示数据）

只想先看看界面和功能时用这个。一个容器里同时跑 MySQL 和 OpsFlow，首次启动自动建表、写入默认数据并导入一份演示数据（默认项目、dev/test/prod 环境、流水线视图；不预置服务）：

```bash
docker run -d --name opsflow-allinone -p 8080:8080 -v opsflow-allinone-data:/data ghcr.io/jiaowc/opsflow-allinone:latest
# 首次启动约 1 分钟，打开 http://localhost:8080
```

`latest` 是最新发布版，正式环境请用系列标签 `1.3` 或固定版本，见上面的「支持的版本」。

镜像支持 `linux/amd64` 和 `linux/arm64`。拉取不了 ghcr.io 时可以从源码自己构建：`docker build -f Dockerfile.allinone --build-arg OPSFLOW_VERSION="$(cat VERSION)" -t ghcr.io/jiaowc/opsflow-allinone:"$(cat VERSION)" .`

初始账号 **admin / admin**，这是公开的演示口令，**首次登录后请修改**（系统会强制要求改密）。

仅用于体验 / 演示，正式使用请用下面的部署方式。持久化、关闭演示数据等说明见 [部署文档「体验镜像」](docs/deployment/DEPLOYMENT.md#体验镜像all-in-one)。

### 正式部署

三种方式，部署包在 [Releases](https://github.com/jiaowc/opsflow/releases) 下载，详细步骤见 [部署文档](docs/deployment/DEPLOYMENT.md)：

| 方式 | 部署包 | 需要准备 |
|---|---|---|
| jar 包 | `opsflow-<版本>.tar.gz`：`opsflow.jar`、`opsflow.sh`、`config/application.yml` | Java 17+、MySQL 8.0 |
| docker 单服务 | `opsflow-docker-<版本>.tar.gz`：`opsflow-docker.sh`、`config/application.yml` | Docker、MySQL 8.0 |
| docker-compose 一体（MySQL + 程序） | `opsflow-compose-<版本>.tar.gz`：`docker-compose.yml`、`env.example` | Docker + Compose V2 |

服务器不能访问外网和镜像仓库时，用带镜像的离线安装包：`opsflow-offline-<版本>-linux-<arch>.tar.gz`（Docker Compose 单机，自带 MySQL，`sudo ./install.sh` 一键安装）或 `opsflow-offline-docker-<版本>-linux-<arch>.tar.gz`（docker 单服务，连自己的 MySQL），见 [部署文档「离线安装包」](docs/deployment/DEPLOYMENT.md#离线安装包内网)。

jar 包和 docker 单服务只改 `config/application.yml` 里的数据库连接，然后用脚本启停：

```bash
tar xzf opsflow-1.3.0.tar.gz && cd opsflow-1.3.0
vi config/application.yml && chmod 600 config/application.yml   # 改库地址、账号、密码
./opsflow.sh start                     # 另有 stop / restart / status；会自动建好 data/、logs/
```

docker-compose 一体：

```bash
tar xzf opsflow-compose-1.3.0.tar.gz && cd opsflow-compose-1.3.0
cp env.example .env && vi .env           # 改两个数据库密码
docker compose up -d
```

浏览器打开 `http://<服务器地址>:8080`，初始账号 `admin` / `admin`，首次登录会被要求修改密码。上线检查清单、systemd、反向代理、备份与升级见 [部署文档](docs/deployment/DEPLOYMENT.md)。

已有 Kubernetes 集群时也可以用 Helm 部署（单副本，连外部 MySQL；先建主密钥和数据库口令的 Secret，见 [部署文档「Kubernetes（Helm）」](docs/deployment/DEPLOYMENT.md#kuberneteshelm)）：

```bash
helm install opsflow oci://ghcr.io/jiaowc/charts/opsflow --version <版本> -n opsflow -f my-values.yaml
```

### 从源码运行（开发）

需要 JDK 17、Maven 3.6+ 和 MySQL 8.0。建一个空库，表结构和默认数据由程序启动时自动建立：

```bash
mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS opsflow DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"
export DB_PASSWORD='你的库密码'                                  # 库不在本机时再设 DB_URL、DB_USERNAME
mvn clean package -DskipTests
java -jar app/target/opsflow.jar                                # 在项目根目录执行
```

也可以 `docker compose up -d --build`，从源码构建镜像并连同 MySQL 一起启动。JDK 版本、本地辅助环境（构建节点、Harbor、kind 集群）、测试和前端检查见 [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)。

要真正跑流水线，还需要通过 SSH 接入的构建节点和作为部署目标的 Kubernetes 集群，配置顺序见 [使用文档](docs/USAGE.md)。

## 配置文件管理

- 只有一个配置文件 `config/application.yml`，一个 jar 适用所有环境
- 数据库连接：jar 包、docker 单服务直接写在部署目录的 `config/application.yml`；compose、K8s 用环境变量 `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` 注入。其他项可改配置文件或用环境变量覆盖
- ⚠️ 不要把真实密码提交到 Git；生产环境用环境变量或 K8s Secret
- 凭据等敏感信息加密存库，主密钥请与数据库一起备份

完整说明见 [config/README.md](config/README.md)。

## API 示例

日常操作都可以在管理后台完成，下面是构建相关的几个接口：

| 接口 | 说明 |
| --- | --- |
| `POST /api/build/start` | 启动构建任务 |
| `GET /api/build/{jobId}` | 查询构建状态 |
| `GET /api/build/jobs?envId=3` | 构建任务列表 |
| `GET /api/build/service/{serviceId}/branches` | 服务的分支列表 |
| `GET /api/build/envs` | 环境列表 |
| `GET /api/build/nodes?random=true` | 构建节点列表 |
| `GET /api/component/list` | 组件列表 |
| `POST /api/component/{id}/test` | 测试组件连接 |

启动构建的请求体：

```json
{
  "serviceId": 1,
  "envId": 1,
  "pipelineTemplateId": 3,
  "branch": "develop",
  "gitType": "branch"
}
```

## 文档

- [使用文档](docs/USAGE.md)
- [升级说明](docs/UPGRADE.md)
- [社区版与企业版的边界](docs/licensing/OPEN_CORE_BOUNDARY.md)
- [部署文档](docs/deployment/DEPLOYMENT.md)（jar 包、docker 单服务、docker-compose 一体、体验镜像、上线检查清单）
- [技术架构](docs/ARCHITECTURE.md)
- [开发指南](docs/DEVELOPMENT.md)
- [参与贡献](CONTRIBUTING.md)（Issue、PR 流程和要求）
- [配置说明](config/README.md)
- [数据库脚本说明](scripts/database/README.md)

## 许可证

Copyright (C) 2026 jiaowc

社区版以 [GNU Affero General Public License v3.0](LICENSE)（AGPL-3.0-only）开源。

- 自己或公司内部部署使用，不修改源码：不需要做任何额外的事。
- 修改了源码并分发，或者把修改后的版本通过网络提供给别人使用（例如托管服务）：必须按 AGPLv3 向这些用户提供修改后的完整源码。
- 不想受 AGPLv3 约束（例如做成闭源产品或闭源托管服务）：可以联系获取商业授权。

企业版功能不在本仓库，需单独订阅，见 <https://www.opslink.cn>。
