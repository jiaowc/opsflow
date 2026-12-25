# OpsFlow 部署文档

本文介绍社区版的五种部署方式，以及上线前检查、备份与恢复、升级和常见问题。版本间的行为和接口变化见 [UPGRADE.md](../UPGRADE.md)。

## 怎么选

| 方式 | 需要准备 | 数据库 | 是否适合生产 |
|---|---|---|---|
| [① jar 包](#jar-包) | Java 17 或更高版本、git；直连 K8s 集群时还要 kubectl | 自己的 MySQL | 适合 |
| [② docker 单服务](#docker-单服务) | Docker | 自己的 MySQL | 适合 |
| [③ docker-compose 一体](#docker-compose-一体) | Docker + Compose V2 | Compose 自带一个 MySQL 容器 | 适合，单机部署推荐 |
| [④ 体验镜像](#体验镜像all-in-one) | Docker | 容器内置 MySQL，带演示数据 | **不适合**：库和程序在同一个容器里，不能分开升级、备份和扩容 |
| [⑤ Kubernetes（Helm）](#kuberneteshelm) | Kubernetes 1.29+、Helm 3.14+ | 自己的 MySQL（chart 内置的 MySQL 只用于测试） | 适合，单副本 |

五种方式用的是同一个程序，库结构也相同。体验完想正式使用时，按 ①～③ 或 ⑤ 新部署一套即可，体验镜像里的演示数据不需要迁移。

①～③ 的部署包在每个版本的 [Releases](https://github.com/jiaowc/opsflow/releases) 页面下载，每个包旁边有 `.sha256` 校验文件：

| 部署包 | 内容 | 用于 |
|---|---|---|
| `opsflow-<版本>.tar.gz` | `opsflow.jar`、`opsflow.sh`、`config/application.yml` | ① jar 包 |
| `opsflow-docker-<版本>.tar.gz` | `opsflow-docker.sh`、`config/application.yml` | ② docker 单服务 |
| `opsflow-compose-<版本>.tar.gz` | `docker-compose.yml`、`env.example` | ③ docker-compose 一体 |
| `opsflow-<版本>.tgz` | Helm chart（与下面 OCI 仓库里的相同，给不能访问 ghcr 的环境离线安装） | ⑤ Kubernetes（Helm） |
| `opsflow-offline-<版本>-linux-<arch>.tar.gz` | 程序镜像 + MySQL 镜像 + 安装 / 升级 / 回退脚本 + 手册 | 内网用的 Docker Compose 单机，见 [离线安装包](#离线安装包内网) |
| `opsflow-offline-docker-<版本>-linux-<arch>.tar.gz` | 程序镜像 + `opsflow-docker.sh`、`config/application.yml` + 手册 | 内网用的 ② docker 单服务，见 [离线安装包](#离线安装包内网) |

镜像由 CI 在发版时构建和发布，都支持 `linux/amd64` 和 `linux/arm64`：

| 镜像 | 用途 |
|---|---|
| `ghcr.io/jiaowc/opsflow` | 程序镜像，用于 ②、③ 和 ⑤ |
| `ghcr.io/jiaowc/opsflow-allinone` | 体验镜像，用于 ④ |

Helm chart 发布在 `oci://ghcr.io/jiaowc/charts/opsflow`，版本号和程序版本一致，用于 ⑤。

### 直连 K8s 集群

集群的连接方式是「直连」时，平台在自己所在的机器或容器里执行 `kubectl`：

- **容器方式（②～⑤ 和离线安装包）**：镜像已自带 kubectl 1.37.4，不用另外安装。
- **jar 包方式**：需要自己在运行平台的机器上装 `kubectl`，并保证启动平台的用户在 `PATH` 里能找到它（用 `kubectl version --client` 确认），安装方法见 [Kubernetes 官方文档](https://kubernetes.io/zh-cn/docs/tasks/tools/install-kubectl-linux/)。
- **版本**：`kubectl` 官方支持和集群相差 1 个小版本，自带的 1.37 对应 1.36～1.38 的集群。集群版本差得更多时，在集群上改用「通过代理节点」，选一台装了对应版本 `kubectl` 的机器。
- **容器里的 `127.0.0.1` 是容器自己。** kubeconfig 的 `server` 写成 `https://127.0.0.1:6443` 或 `localhost` 时，容器里连不上集群，要改成容器能访问的地址（如 API Server 的内网 IP 或域名）。这个地址还要在 API Server 证书的有效名称里，否则会报 `x509` 证书错误。kind、minikube、k3s 默认生成的 kubeconfig 通常就是 `127.0.0.1`。

### 镜像标签

版本号规则：只修 bug 升末位（1.1.1、1.1.2…），加新功能或有不兼容改动升中位（1.2.0），每个 `x.y.0` 是该系列的第一个版本。

| 标签 | 内容 | 适合 |
|---|---|---|
| `1.1`（系列标签） | 1.1 系列的最新修复版，只收 bug 修复，不带新功能 | 正式环境，想自动拿到修复又不想被新功能打扰 |
| `1.1.0`（具体版本） | 固定不变 | 正式环境，每次升级都自己决定、先看升级说明 |
| `latest` | 最新发布的版本，可能是新系列（含新功能和行为变化） | 体验、试新功能 |

只维护最新版本：发布 1.2.0 之后，`1.1` 标签不再更新，1.1 系列里发现的问题只在新版本里修复，需要升级到新系列才能拿到。升到新系列（如 1.1 → 1.2）前先看 [升级说明](../UPGRADE.md)，按下文「升级」备份后再换版本。

---

## 准备数据库（① 和 ② 需要）

- MySQL 8.4 或 8.0，推荐 8.4 LTS（8.0 已于 2026 年 4 月停止官方支持，新部署请用 8.4），字符集 `utf8mb4`。账号用 MySQL 默认的认证插件即可（`caching_sha2_password`）。
- 建一个空库和程序用的账号。表结构和默认数据（角色权限、初始管理员、步骤定义、默认模版、通用流水线）由程序启动时自动建立：

```sql
-- 示例，按你们的环境修改密码和允许连接的地址
CREATE DATABASE IF NOT EXISTS opsflow DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'opsflow'@'%' IDENTIFIED BY '<程序账号密码>';
GRANT ALL PRIVILEGES ON opsflow.* TO 'opsflow'@'%';
```

- 程序账号需要这个库的建表和读写权限，因为启动时要执行迁移。如果生产库不允许程序账号改表结构，见 [上线检查清单](#生产上线检查清单) 里的 `OPSFLOW_DB_MIGRATE`。

**示例：单独起一个 MySQL 容器。** 手上没有现成的 MySQL 时：

```bash
docker run -d --name opsflow-db --restart unless-stopped \
  -e MYSQL_ROOT_PASSWORD=<root 密码> \
  -e MYSQL_DATABASE=opsflow -e MYSQL_USER=opsflow -e MYSQL_PASSWORD=<程序账号密码> \
  -p 3306:3306 -v opsflow-db:/var/lib/mysql \
  mysql:8.4.13 --character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci
```

### 改配置文件

① 和 ② 都只用一个配置文件，在部署目录的 `config/application.yml`，至少改数据库连接这三项：

```yaml
spring:
  datasource:
    url: ${DB_URL:jdbc:mysql://<库地址>:3306/opsflow?useUnicode=true&characterEncoding=utf8&connectionCollation=utf8mb4_unicode_ci&serverTimezone=Asia/Shanghai}
    username: ${DB_USERNAME:opsflow}
    password: <程序账号密码>
```

- `url`、`username` 改 `${...:默认值}` 冒号后面的默认值；`password` 直接写密码。
- 文件里有密码，执行 `chmod 600 config/application.yml`。
- 其他配置（端口 `server.port`、数据保留天数等）也在这个文件里改。每一项都可以用环境变量覆盖，规则见 [config/README.md](../../config/README.md)。

---

## jar 包

部署目录里是程序 `opsflow.jar`、启停脚本 `opsflow.sh` 和配置 `config/application.yml`。机器上需要 Java 17 或更高版本（JRE 即可）和 `git`（加载服务分支 / Tag 时平台在本机执行 `git ls-remote`，没有会报 `Cannot run program "git"`；如 `apt install git`、`dnf install git-core`），有 `curl` 时脚本会等健康检查通过再返回。容器方式的镜像里已自带 git。要直连 K8s 集群时还要装 `kubectl`，见上文 [直连 K8s 集群](#直连-k8s-集群)。

```bash
tar xzf opsflow-1.1.0.tar.gz && cd opsflow-1.1.0
vi config/application.yml     # 改数据库连接，见上一节
chmod 600 config/application.yml
./opsflow.sh start
```

浏览器打开 `http://<服务器地址>:8080`，初始账号 **admin / admin**，首次登录会被要求修改密码。

| 操作 | 命令 |
|---|---|
| 启动（已在运行时不重复启动） | `./opsflow.sh start` |
| 停止（先正常退出，30 秒还没退出就强制结束） | `./opsflow.sh stop` |
| 重启 | `./opsflow.sh restart` |
| 查看状态和健康检查 | `./opsflow.sh status` |
| 看日志 | `tail -f logs/app.log` |

- `start` 前先检查：`config/application.yml` 不存在就报错退出；`data/`（凭据加密主密钥 `secret.key`、流水线日志）、`logs/`（`app.log`，每次启动把上一份改名备份，保留最近 5 份）不存在就创建，已存在但当前用户写不进去就报错退出。
- 启动失败时脚本打印日志最后 50 行，返回非 0。运行时还会生成 `opsflow.pid`。
- 脚本开头列了可调的环境变量：`JAVA_HOME`、`JAVA_OPTS`（默认 `-Xms256m -Xmx512m`）、`SERVER_PORT`、启停等待时间等。

开机自启和崩溃后自动拉起，用 systemd 调用这个脚本，见下面的 [systemd 示例](#systemd-示例jar-包)。

---

## docker 单服务

只跑程序容器，连接已有的 MySQL。部署目录里是启停脚本 `opsflow-docker.sh` 和配置 `config/application.yml`（和 jar 包是同一份配置）。

```bash
tar xzf opsflow-docker-1.1.0.tar.gz && cd opsflow-docker-1.1.0
vi config/application.yml     # 改数据库连接
chmod 600 config/application.yml
./opsflow-docker.sh start
```

- **容器里的 `127.0.0.1` 是容器自己。** 数据库在本机时，`url` 里写宿主机的内网 IP，或写 `host.docker.internal`（脚本已加 `--add-host host.docker.internal:host-gateway`）；写成 `127.0.0.1` / `localhost` 时脚本会提醒。
- `config/application.yml` 以只读方式挂进容器；权限是 600 时容器内部会自动处理，不用放宽。
- `data/`、`logs/` 挂在部署目录下，删除或重建容器不丢；`start` 前和 jar 包一样检查目录（没有就创建，写不进去就报错）。

| 操作 | 命令 |
|---|---|
| 启动 | `./opsflow-docker.sh start` |
| 停止（停止并删除容器，数据保留） | `./opsflow-docker.sh stop` |
| 重启（按当前镜像和参数重建容器） | `./opsflow-docker.sh restart` |
| 查看状态和健康检查 | `./opsflow-docker.sh status` |
| 看日志 | `./opsflow-docker.sh logs` |
| 导入部署目录 `images/` 里 `docker save` 导出的镜像（本机已有该镜像时跳过；没有 `images/` 时什么都不做） | `./opsflow-docker.sh load` |
| 首次部署：先 `load` 再 `start`（没有 `images/` 时等同 `start`） | `./opsflow-docker.sh install` |

部署目录下有 `license/` 目录时，`start` 会把它只读挂到容器的 `/app/license`（需要 License 的发行版用；社区版部署包没有这个目录，不受影响）。

服务器不能访问 `ghcr.io` 时，直接用带镜像的 [离线安装包](#离线安装包内网)（`opsflow-offline-docker-<版本>-linux-<arch>.tar.gz`）最省事。也可以自己在一台能联网、**和服务器同架构**的机器上导出镜像，拷到部署目录的 `images/` 里，再用 `install` 导入并启动：

```bash
# 能联网的机器（版本号和部署包一致）
docker pull ghcr.io/jiaowc/opsflow:1.1.0
docker save -o opsflow-1.1.0.tar ghcr.io/jiaowc/opsflow:1.1.0

# 服务器：解压部署包、改好配置后
mkdir -p images && cp /path/to/opsflow-1.1.0.tar images/
./opsflow-docker.sh install
```

镜像名和标签要和脚本里 `OPSFLOW_IMAGE` 的默认值一致，否则导入后脚本会提示找不到镜像。导出机和服务器架构不同时（如在 Mac M 系列上给 x86_64 服务器导出），`pull` 要加 `--platform linux/amd64`，并且导出机的 Docker 要用经典镜像存储：containerd 镜像存储（Docker 29 新装默认，Docker Desktop 的 Use containerd for pulling and storing images）下，拉到的其他架构镜像 `docker save` 时会找不到。

可调的环境变量：`OPSFLOW_IMAGE`（默认是部署包对应版本的镜像）、`OPSFLOW_PORT`（默认 8080）、`OPSFLOW_CONTAINER`（默认 `opsflow`）、`JAVA_OPTS`。容器设置了 `--restart unless-stopped`，Docker 重启后自动拉起。

---

## docker-compose 一体

一条命令拉起 **MySQL + OpsFlow** 两个容器，适合单机部署。需要 Docker Engine 20+（或 Docker Desktop）带 Compose V2，建议可用内存 ≥ 2GB。

```bash
tar xzf opsflow-compose-1.1.0.tar.gz && cd opsflow-compose-1.1.0
cp env.example .env && chmod 600 .env
vi .env                       # 改两个数据库密码，必须在第一次启动前改
docker compose up -d
```

浏览器打开 `http://<服务器地址>:8080`，初始账号 **admin / admin**。

| 操作 | 命令 |
|---|---|
| 查看状态 | `docker compose ps` |
| 程序日志 | `docker compose logs -f opsflow` |
| 停止（保留数据） | `docker compose down` |
| 停止并清空数据库 | `docker compose down -v`（**数据全部删除，不可恢复**） |

`.env` 里的配置：

| 变量 | 说明 | 默认 |
|------|------|------|
| `MYSQL_ROOT_PASSWORD` | MySQL root 密码（必填） | 无 |
| `MYSQL_PASSWORD` | 程序账号 `opsflow` 的密码（必填） | 无 |
| `OPSFLOW_IMAGE` | 程序镜像和版本 | 部署包对应版本 |
| `OPSFLOW_PORT` | 控制台端口 | `8080` |
| `JAVA_OPTS` | JVM 参数 | `-Xms256m -Xmx512m` |
| `OPSFLOW_SECRET_KEY` | 凭据加密主密钥（Base64 编码的 32 字节，`openssl rand -base64 32` 生成）；空则首次启动自动生成 `./data/secret.key` | 空 |
| `OPSFLOW_WEBHOOK_SECRET` | Git Webhook 密钥，空则关闭 Webhook | 空 |

数据库连接由 Compose 自动注入（指向 `mysql` 容器），不需要 `application.yml`。其他配置项用环境变量覆盖，加在 `docker-compose.yml` 的 `opsflow.environment` 下，变量名见 [config/README.md](../../config/README.md)。MySQL 默认不映射到宿主机端口，需要时取消 `docker-compose.yml` 里 `ports` 的注释（只绑本机）。

持久化：`./data`（流水线日志、主密钥 `secret.key`）、`./logs`、Docker 卷 `opsflow-mysql`（数据库文件；实际卷名带 compose 项目名前缀，默认是目录名，如 `opsflow-compose-100_opsflow-mysql`）。

### MySQL 8.4

compose 包自带的 MySQL 是 `mysql:8.4.13`，新装不用看这一节。程序同时支持 8.0 和 8.4：`docker-compose.yml` 里用的是 MySQL 8.0 的可以继续用，按[升级](#升级)只改 `.env` 里的 `OPSFLOW_IMAGE` 不会动 MySQL。

把 MySQL 8.0 的数据卷升到 8.4（可选）：

1. 按[备份与恢复](#备份与恢复)备份数据库和 `./data`。
2. 编辑 `docker-compose.yml` 的 `mysql` 服务：`image` 改成 `mysql:8.4.13`；`command` 里的 `--default-authentication-plugin=mysql_native_password` **必须删掉**（8.4 没有这个参数，带着它 MySQL 起不来），换成 `--mysql-native-password=ON`（8.0 数据卷里的账号是 `mysql_native_password`，8.4 默认不加载这个插件，不打开就登录不了）。可以直接拿 compose 包里的 `docker-compose.yml` 对照。
3. `docker compose up -d`。MySQL 第一次启动时自动升级数据卷（`docker compose logs mysql` 里有 `Server upgrade from '80046' to '80413' completed`），然后程序照常启动。

**升级是单向的**：8.4 升级过的数据卷不能再用 8.0 打开（8.0 启动时报 `Cannot downgrade from 80413 to 80046` 后退出）。之后要回退程序，只改回 `OPSFLOW_IMAGE`，MySQL 保持 8.4。确实要把 MySQL 退回 8.0，只能用升级前的备份导入一个新的 8.0 数据卷：

```bash
# 数据卷的实际名字带 compose 项目名前缀（默认是目录名），先从 MySQL 容器上读出来
vol="$(docker inspect -f '{{range .Mounts}}{{if eq .Destination "/var/lib/mysql"}}{{.Name}}{{end}}{{end}}' "$(docker compose ps -q mysql)")"
echo "$vol"
docker compose down                                    # 不要加 -v
# 升级过的卷先拷一份留底（确认 8.0 恢复无误后再删 ${vol}-84），再删掉原卷，让 8.0 用空卷重新初始化
docker volume create "${vol}-84"
docker run --rm -v "$vol":/from -v "${vol}-84":/to mysql:8.4.13 sh -c 'cp -a /from/. /to/'
docker volume rm "$vol"
# docker-compose.yml 改回 mysql:8.0.46 和 --default-authentication-plugin=mysql_native_password，然后只起 MySQL（新的空卷）
docker compose up -d mysql
docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot opsflow' < opsflow-<升级前>.sql
docker compose up -d
```

**把 `mysql_native_password` 账号改成 `caching_sha2_password`（可选）**：`--mysql-native-password=ON` 在 8.4 整个生命周期都可以用，但 MySQL 9.0 删除了这个插件，以后升 9.x 之前必须改。在 compose 目录执行（口令取 MySQL 容器自己的环境变量，口令里不能有 `"`、`$`、`\`）：

```bash
docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -e "
ALTER USER IF EXISTS \"opsflow\"@\"%\" IDENTIFIED WITH caching_sha2_password BY \"$MYSQL_PASSWORD\";
ALTER USER IF EXISTS \"root\"@\"%\" IDENTIFIED WITH caching_sha2_password BY \"$MYSQL_ROOT_PASSWORD\";
ALTER USER IF EXISTS \"root\"@\"localhost\" IDENTIFIED WITH caching_sha2_password BY \"$MYSQL_ROOT_PASSWORD\";
SELECT user, host, plugin FROM mysql.user WHERE user IN (\"root\", \"opsflow\");"'
```

三个账号都显示 `caching_sha2_password` 后，`--mysql-native-password=ON` 可以留着（不影响），也可以删掉。

---

## 离线安装包（内网）

服务器不能访问外网和镜像仓库时用。镜像打在包里，解压后运行脚本从包里导入镜像并启动，全程不需要 `docker pull`。每个版本的 [Releases](https://github.com/jiaowc/opsflow/releases) 页面有四个包（两种方式 × 两个架构），各带 `.sha256`，每个几百 MB：

| 离线安装包 | 数据库 | 用法 |
|---|---|---|
| `opsflow-offline-<版本>-linux-<arch>.tar.gz`（Docker Compose 单机） | 包里自带 MySQL 镜像 | 解压后 `sudo ./install.sh`：自动生成数据库口令和凭据加密主密钥，导入镜像，安装到 `/opt/opsflow` 并启动；升级用新版本包里的 `upgrade.sh`（先自动备份），出问题用 `rollback.sh` 回到升级前 |
| `opsflow-offline-docker-<版本>-linux-<arch>.tar.gz`（docker 单服务） | 自己的 MySQL | 解压后改 `config/application.yml` 的数据库连接，`sudo ./opsflow-docker.sh install`（导入镜像并启动）；日常操作和上面「docker 单服务」相同 |

`<arch>` 按服务器的 CPU 选：x86_64 选 `amd64`，aarch64 选 `arm64`（`uname -m` 查看）。包里的 `INSTALL.md` 是完整的安装、升级、回退、备份说明，`docs/USAGE.md` 是本版本的功能说明，离线也能看。

```bash
# 以 Docker Compose 单机为例：在能联网的机器上下载包和同名 .sha256，拷到服务器后
sha256sum -c opsflow-offline-1.1.0-linux-amd64.tar.gz.sha256
tar xzf opsflow-offline-1.1.0-linux-amd64.tar.gz && cd opsflow-offline-1.1.0-linux-amd64
sudo ./install.sh             # 可选 --dir /opt/opsflow --port 8080 --bind 0.0.0.0
```

需要 Docker 20.10+（Compose 单机还要 Compose V2），用 root 或 sudo 运行。包里的程序镜像就是公开发布的 `ghcr.io/jiaowc/opsflow:<版本>`（标签不变），导入后本机已有这个镜像，不会再去拉取。

离线包的 Compose 单机和上面 ③ 的 `opsflow-compose-<版本>.tar.gz` 是**两套不同的安装方式**：离线包装在 `/opt/opsflow`，用 `.env` 里的 `OPSFLOW_VERSION` 指定版本，数据库在 Compose 项目 `opsflow` 的卷 `mysql-data` 里；③ 用 `OPSFLOW_IMAGE` 指定版本，数据库卷是 `opsflow-mysql`。两者的升级步骤不通用：选定一种后，一直用同一种的新版本包升级；要换方式，按「备份与恢复」导出数据库和 `data/`，再导入新装的一套。两套不要在同一台机器上同时运行（端口和容器名冲突，`install.sh` 检测到已有 `opsflow` 项目的容器会拒绝安装）。

---

## 体验镜像（all-in-one）

一个镜像、一个容器，内置 MySQL 8.4 和演示数据，`docker run` 之后直接可用。**只用于体验和演示**，正式使用请用 ①～③。

```bash
docker run -d --name opsflow-allinone -p 8080:8080 \
  -v opsflow-allinone-data:/data ghcr.io/jiaowc/opsflow-allinone:latest
```

首次启动约 1 分钟（初始化数据库、建表、导入演示数据），`docker logs -f opsflow-allinone` 可以看进度。浏览器打开 `http://localhost:8080`，初始账号 **admin / admin**。这是公开的演示口令，首次登录时系统会强制要求修改（新密码至少 8 位）。

内存建议 ≥ 1.5GB；`JAVA_OPTS` 默认 `-Xms256m -Xmx512m`，可用 `-e JAVA_OPTS=...` 调整。

也可以在源码目录用 Compose 示例启动（本地没有镜像时自动拉取，加 `--build` 则从源码构建）：

```bash
docker compose -f docker-compose.allinone.yml up -d
```

拉取不了 ghcr.io，或想用当前源码构建时：

```bash
docker build -f Dockerfile.allinone --build-arg OPSFLOW_VERSION="$(cat VERSION)" -t ghcr.io/jiaowc/opsflow-allinone:"$(cat VERSION)" .
```

不传 `--build-arg OPSFLOW_VERSION="$(cat VERSION)"` 时，镜像的 `org.opencontainers.image.version` 标签是 `dev`；只影响标签，程序里的版本号（`/api/health`）来自源码，不受影响。

### 带了哪些数据

| 来源 | 内容 |
|------|------|
| 默认数据（Flyway，和其他部署方式相同） | 管理员 `admin`、8 个预置角色及权限（见[使用说明「用户、角色与权限」](../USAGE.md#7-用户角色与权限)）、步骤定义、Dockerfile / Deployment / Service 模版、通用流水线 |
| 演示数据（`scripts/docker/allinone/demo-data.sql`） | 项目 `default`、占位集群 `demo-k8s`、环境 `dev` / `test` / `prod`、组件 `github` 和 `harbor-demo`、节点 `build-node-demo` / `deploy-node-demo`、3 个流水线视图（不预置服务，服务管理从空开始） |

演示数据里**没有任何凭据**，集群、Harbor 和构建 / 部署节点都是 `example.com` 占位地址（节点为离线状态）。可以浏览和配置，但要真正跑通流水线，需要在界面上添加自己的构建节点、集群 kubeconfig 和镜像仓库。

不想要演示数据（只保留默认数据）：首次启动时加 `-e OPSFLOW_DEMO_DATA=false`。这个开关只在首次启动时生效。

### 数据与持久化

所有数据都在容器的 `/data` 下：

| 路径 | 内容 |
|------|------|
| `/data/mysql` | 数据库文件 |
| `/data/app` | 流水线日志、凭据加密主密钥 `secret.key` 等 |
| `/data/logs` | 预留的日志目录；容器内应用和 MySQL 的日志都输出到 `docker logs` |
| `/data/.db-password` | 内置数据库的口令：首次启动随机生成，镜像里没有固定口令 |
| `/data/.seed-done` | 初始化标记：存在时不再导入演示数据 |

- 挂了卷（上面的 `-v opsflow-allinone-data:/data`）：删除容器、换新镜像重建，数据都还在，不会重复初始化。
- 没挂卷：`docker restart` 不丢数据；`docker rm` 后数据随匿名卷一起丢弃，下次是全新的演示环境。
- 建议用命名卷，不要把 `/data` 绑定到 macOS / Windows 的宿主机目录（MySQL 数据目录在这类文件系统上容易有权限和性能问题）。
- 清空重来：`docker rm -f opsflow-allinone && docker volume rm opsflow-allinone-data`。

内置 MySQL 只监听容器内的 `127.0.0.1`，不对外暴露。需要进库查看时：

```bash
docker exec -it opsflow-allinone mysql opsflow
```

停止时入口脚本会先停应用、再正常关闭 MySQL。`docker stop` 默认只等 10 秒，建议 `docker stop -t 60 opsflow-allinone`（Compose 示例里已设 `stop_grace_period: 1m`）。即使被强杀，下次启动 InnoDB 也会自动恢复。

---

## Kubernetes（Helm）

chart 发布在 `oci://ghcr.io/jiaowc/charts/opsflow`，版本号和程序版本一致（每个版本的 Releases 页面也附了同一个 chart 包 `opsflow-<版本>.tgz`），源码在 [deploy/helm/opsflow](../../deploy/helm/opsflow/)，全部配置项见 chart 的 [README](../../deploy/helm/opsflow/README.md)。下面的 `<版本>` 换成要安装的版本号，如 `1.1.0`。

### 限制与要求

- **只能单副本**：会话保存在进程内存，流水线在进程内执行，日志写本地盘，定时清理每个副本都会跑。所以 chart 固定 1 个副本，用 `Recreate` 方式更新：**升级、改配置都会先停旧 Pod 再起新 Pod，期间正在执行的流水线会中断**，请在维护窗口操作。
- Kubernetes 1.29 及以上，Helm 3.14 及以上（Helm 4 也可以）。
- 一个能动态创建 `ReadWriteOnce` 卷的 StorageClass（默认 10Gi，放流水线日志和品牌 Logo）。
- **外部 MySQL 8.4 或 8.0**（推荐 8.4），字符集 `utf8mb4`，建库方法见上文「准备数据库」。chart 里的内置 MySQL（`mysql.enabled=true`）只用于测试和体验，不做备份，不保证升级时的数据安全。
- 默认以镜像里的 `opsflow` 用户（uid/gid 999）非 root 运行，满足 Pod Security Standards 的 `restricted` 级别，命名空间可以开 `restricted` 强制。
- 应用不访问所在集群的 API，默认不挂载 ServiceAccount 令牌。部署目标集群的 kubeconfig 在页面上录入，加密保存在数据库里。

### 1. 建命名空间和 Secret

chart 不生成主密钥和外部数据库口令，安装前先建好 Secret。缺少主密钥的 Secret 时，chart 会拒绝安装：主密钥要是落在 Pod 的临时目录里，Pod 重建后已保存的凭据就都解不开了。

```bash
kubectl create namespace opsflow
# 可选：开启 Pod 安全标准 restricted 级别
kubectl label namespace opsflow pod-security.kubernetes.io/enforce=restricted

# 凭据加密主密钥：Base64 编码的 32 字节。务必另外备份，丢失后已保存的凭据无法解密
kubectl -n opsflow create secret generic opsflow-secret-key \
  --from-literal=secret-key="$(openssl rand -base64 32)"

# 数据库口令
kubectl -n opsflow create secret generic opsflow-db --from-literal=db-password='<口令>'

# 可选：Git Webhook 校验密钥，不建则关闭 Webhook
kubectl -n opsflow create secret generic opsflow-webhook --from-literal=webhook-secret="$(openssl rand -hex 32)"
```

从 Docker Compose 或 jar 迁移过来时，主密钥**必须用原来的**，不要新生成：

- 原来用 `./data/secret.key` 的，直接把文件做成 Secret（文件里是 Base64 文本，可以原样使用）：`kubectl -n opsflow create secret generic opsflow-secret-key --from-file=secret-key=data/secret.key`；
- 原来用 `OPSFLOW_SECRET_KEY` 环境变量的，用同一个值。

### 2. 写配置并安装

`my-values.yaml` 示例：

```yaml
database:
  external:
    host: mysql.example.internal
    port: 3306
    name: opsflow
    username: opsflow
    existingSecret: opsflow-db
secretKey:
  existingSecret: opsflow-secret-key
webhookSecret:
  existingSecret: opsflow-webhook     # 不用 Webhook 就删掉这两行
ingress:
  enabled: true
  className: nginx
  hosts:
    - host: ops.example.com
      paths:
        - path: /
          pathType: Prefix
  tls:
    - secretName: ops-example-com-tls
      hosts:
        - ops.example.com
```

```bash
helm install opsflow oci://ghcr.io/jiaowc/charts/opsflow --version <版本> -n opsflow -f my-values.yaml
kubectl -n opsflow rollout status deployment/opsflow --timeout=10m
helm test opsflow -n opsflow      # 从集群内访问 /api/health
```

不能访问 ghcr 时，从 Releases 下载 `opsflow-<版本>.tgz`，把上面的 `oci://…` 换成这个文件：`helm install opsflow ./opsflow-<版本>.tgz -n opsflow -f my-values.yaml`；镜像先导入自己的镜像仓库，再用 `image.repository` 和 `imagePullSecrets` 指过去。

首次启动要建表，1～3 分钟后就绪。浏览器打开后初始账号 **admin / admin**，首次登录会被要求修改密码。不用 Ingress 时，用 `kubectl -n opsflow port-forward svc/opsflow 8080:8080` 后打开 <http://127.0.0.1:8080>。

只想体验时，可以用内置 MySQL，不用准备外部库和数据库 Secret（口令由 chart 随机生成，保存在 Secret `opsflow-mysql`）：

```bash
helm install opsflow oci://ghcr.io/jiaowc/charts/opsflow --version <版本> -n opsflow \
  --set secretKey.existingSecret=opsflow-secret-key --set mysql.enabled=true
```

### 3. 说明

- **探针**：启动和就绪探针走 `/api/health`（含数据库检查），存活探针只检查 8080 端口。数据库短暂故障时 Pod 会从 Service 摘掉，但不会因此被反复重启。首次建库和迁移最长等 5 分钟（`probes.startup`）。
- **Ingress**：ingress-nginx 默认会传 `X-Forwarded-Host`，不需要额外配置。如果你们的入口改写了 `Host`、又不传 `X-Forwarded-Host`，页面上的写操作会被来源校验拒绝，这时设置 `allowedOrigins`（如 `https://ops.example.com`）。上传文件上限是单个 1MB、整个请求 2MB，入口的请求体大小限制不要小于这个值（ingress-nginx 默认 1m，可加注解 `nginx.ingress.kubernetes.io/proxy-body-size: 4m`）。
- **日志**：应用日志只输出到标准输出，用 `kubectl logs` 查看，或由集群的日志采集收集。`/app/logs` 是一个 emptyDir，只放内存溢出时的堆转储。
- **工作区**：流水线里的「本机执行」步骤在 `~/opsflow`（容器内 `/app/opsflow`）下工作，默认在容器的可写层，Pod 重建后清空。确实要在 OpsFlow 所在的 Pod 里构建时，用 `workspace.persistence.enabled=true` 给它单独挂一块盘；一般建议在构建节点上执行。
- **资源**：默认请求 250m CPU / 768Mi 内存，内存上限 1Gi，堆 `-Xmx512m`。调大堆时要同步调大 `resources.limits.memory`，大约多留 400Mi 给堆外内存。
- **其他配置**：没有单独配置项的应用参数，可以用 `extraEnv` 按 Spring 的环境变量写法传入，例如构建记录保留天数 `OPSFLOW_RETENTION_RECORDDAYS=90`。
- **卸载**：`helm uninstall opsflow -n opsflow` 默认保留数据卷 `opsflow-data`（以及内置 MySQL 的数据卷和口令 Secret），重新安装时会接着用。确认不要数据了，再手动 `kubectl -n opsflow delete pvc ...`。

### 4. 从 Docker Compose 迁移

1. 在原环境备份数据库和 `./data`（见[备份与恢复](#备份与恢复)），停掉原来的应用。
2. 把数据库导入 Kubernetes 能访问到的 MySQL（或直接让 chart 连原来的库）。
3. 用原来的主密钥建 Secret（见上面第 1 步），然后安装 chart。
4. 把流水线日志和品牌 Logo 拷进数据卷（不拷也能用，只是看不到历史构建的完整日志和自定义 Logo）：

   ```bash
   pod="$(kubectl -n opsflow get pod -l app.kubernetes.io/name=opsflow,app.kubernetes.io/component=server -o name | head -1)"
   tar -C data -cf - pipeline-logs branding | kubectl -n opsflow exec -i "$pod" -- tar -C /app/data -xf -
   ```

注意：主密钥以 Secret 为准。数据卷里就算带着旧的 `secret.key` 文件，只要 Secret 里的主密钥不同，应用就会用 Secret 里的，旧密钥加密的凭据都会解不开，而且启动时不会报错，要到用凭据时才发现。所以第 3 步一定要用原来的主密钥。

---

## 生产上线检查清单

- [ ] **修改 admin 密码**：首次登录时系统会强制修改。之后给每个人建自己的账号，按角色分配权限，不要共用 admin。
- [ ] **修改默认数据库密码**：Compose 方式改 `.env` 里的 `MYSQL_ROOT_PASSWORD`、`MYSQL_PASSWORD`。改密码要在**第一次启动前**完成：MySQL 容器只在数据卷为空时按这两个值建账号，之后再改 `.env` 不会改库里的密码。
- [ ] **不对外暴露 MySQL 端口**：Compose 方式默认不映射 MySQL 端口；自己取消了 `ports` 的注释时，只绑 `127.0.0.1`，或用防火墙挡住。jar 包和 docker 单服务连的外部 MySQL，用防火墙或云数据库白名单只放行 OpsFlow 所在的机器。
- [ ] **凭据主密钥和数据库一起备份**：凭据、组件认证信息、节点 SSH 密码和私钥、两步验证密钥都用主密钥加密存库。主密钥（`OPSFLOW_SECRET_KEY` 或 `./data/secret.key`）丢失或被换掉后，这些数据都无法解密，只能重新录入。多实例部署时要显式设置 `OPSFLOW_SECRET_KEY`，所有实例必须一致。主密钥不要提交到 Git。
- [ ] **决定是否自动迁移**：默认 `OPSFLOW_DB_MIGRATE=true`，启动时自动执行数据库迁移。设为 `false` 时启动不改库，有未执行的迁移就拒绝启动，每次升级前要先手动执行：

  ```bash
  bash scripts/database/migrate.sh --info --profile=prod   # 查看待执行的版本
  bash scripts/database/migrate.sh --profile=prod          # 执行
  ```

  这个脚本在源码仓库里（部署包不带），从 `config/application.yml` 和环境变量读取数据库连接，规则和程序相同，见 [scripts/database/README.md](../../scripts/database/README.md)。
- [ ] **反向代理和 HTTPS**：对外用 Nginx 等反向代理终止 HTTPS，后端转发到 `8080`，见下面的示例。
- [ ] **进程管理**：jar 包用 systemd 调用 `opsflow.sh` 管理，见下面的示例；docker 单服务和 Compose 已设置 `restart: unless-stopped`。
- [ ] **日志**：容器方式用 `docker logs` 查看，注意给 Docker 配置日志轮转（如 `json-file` 的 `max-size`）。jar 包的日志在部署目录的 `logs/app.log`（每次启动轮转，保留 5 份）。
- [ ] **健康检查**：`GET /api/health`（也可以用 `/health`），免登录。应用和数据库都正常时返回 200，数据库连不上时返回 503，响应里带版本号：

  ```bash
  curl -fsS http://127.0.0.1:8080/api/health
  # {"status":"UP","version":"x.y.z","checks":{"app":"UP","database":"UP"},...}
  ```

  镜像和 Compose 里已经用它做健康检查，负载均衡和监控也可以直接用。
- [ ] **Webhook**：要用 Git 推送自动构建时设置 `OPSFLOW_WEBHOOK_SECRET`，为空时 Webhook 关闭。
- [ ] **数据保留**：每天 03:30 自动清理过期的阶段日志（默认 30 天）、构建记录（默认 180 天，每个任务至少保留最近 50 次）、操作审计（默认 180 天）和已读站内信（标为已读后默认 180 天，`inbox-read-days`，未读不删），按需在 `application.yml` 的 `opsflow.retention` 下调整，或用环境变量覆盖（如 `OPSFLOW_RETENTION_LOG_DAYS=60`、`OPSFLOW_RETENTION_AUDIT_DAYS=365`），改完要重启。
  - 操作审计的天数也可以不重启直接改，改过之后以它为准，配置文件里的 `audit-days` 不再生效：
    - 企业版：在「操作审计」页修改，需要 `system:config` 权限；有 `audit:view` 的人只能查看。
    - 社区版没有审计查询页，用接口修改（需要 `system:config`）：`PUT /api/system/retention/audit`，请求体 `{"days": 365}`。只能填 0（永久保留）或 30～3650；`{"reset": true}` 恢复按配置文件。修改前可以用 `GET /api/system/retention/audit/preview?days=365` 看看现在会删掉多少条。
    - 当前生效的天数和来源用 `GET /api/system/retention/audit` 查看。

### 反向代理示例（Nginx）

```nginx
server {
    listen 443 ssl;
    server_name ops.example.com;

    ssl_certificate     /etc/nginx/ssl/ops.example.com.pem;
    ssl_certificate_key /etc/nginx/ssl/ops.example.com.key;

    location / {
        proxy_pass http://127.0.0.1:8080;
        proxy_set_header Host              $host;
        proxy_set_header X-Forwarded-Host  $host;
        proxy_set_header X-Forwarded-For   $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
}
```

写接口会校验请求的 `Origin` / `Referer` 是否和当前站点一致（防 CSRF）。反向代理改写了 `Host`、又没有传 `X-Forwarded-Host` 时，写操作会被拒绝。这时把对外地址填到 `OPSFLOW_ALLOWED_ORIGINS`（逗号分隔，如 `https://ops.example.com`）。

**审计日志里的客户端 IP**：只有请求直接来自「可信代理」时，才按 `X-Forwarded-For` / `X-Real-IP` 记录真实来源；否则记录连接地址，客户端自己填的转发头不起作用。可信代理由 `OPSFLOW_TRUSTED_PROXIES` 配置（逗号分隔的 IP 或 CIDR）：

- 默认 `127.0.0.0/8,::1/128,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,fc00::/7`，即本机和内网网段。Nginx 和 OpsFlow 在同一台机器、同一个 Docker 网络或内网里时不用改。
- 代理是公网地址（例如云负载均衡从公网回源）时，把代理的网段加进来，否则审计 IP 都会记成代理的地址。写了这个变量就会替换默认值，需要的内网网段要一起写上。
- 设成空串（`OPSFLOW_TRUSTED_PROXIES=`）表示不信任任何代理，只记录连接地址；设成 `0.0.0.0/0,::/0` 表示信任所有地址（不推荐）。
- 多层代理时，`X-Forwarded-For` 从右往左跳过可信地址，取第一个不可信的地址。
- jar 包和 docker 单服务改 `application.yml` 的 `opsflow.security.trusted-proxies`；Compose 部署在 `opsflow` 服务的 `environment` 里加这一项（Compose 文件默认没有透传它）。

上传文件的大小上限是单个 1MB、整个请求 2MB，反向代理的 `client_max_body_size` 不要小于这个值。

### systemd 示例（jar 包）

用 systemd 调用 `opsflow.sh`，开机自启，进程意外退出后自动拉起。假设部署目录是 `/opt/opsflow`、运行用户是 `opsflow`（部署目录属主改成它）。

`/etc/systemd/system/opsflow.service`：

```ini
[Unit]
Description=OpsFlow
After=network-online.target
Wants=network-online.target

[Service]
Type=forking
User=opsflow
WorkingDirectory=/opt/opsflow
PIDFile=/opt/opsflow/opsflow.pid
# 指定 Java 和 JVM 参数时取消注释
#Environment=JAVA_HOME=/usr/lib/jvm/java-17-openjdk
#Environment="JAVA_OPTS=-Xms512m -Xmx1g"
ExecStart=/opt/opsflow/opsflow.sh start
ExecStop=/opt/opsflow/opsflow.sh stop
# 启动脚本最多等 120 秒健康检查
TimeoutStartSec=180
Restart=on-failure
RestartSec=10

[Install]
WantedBy=multi-user.target
```

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now opsflow
sudo systemctl status opsflow
tail -f /opt/opsflow/logs/app.log   # 查看日志
```

用了 systemd 之后，启停改用 `systemctl start|stop|restart opsflow`，不要再直接执行 `opsflow.sh`，否则 systemd 记录的状态和实际不一致。

---

## 备份与恢复

要备份两样东西：**数据库**和**数据目录**（`./data`，里面有凭据主密钥和流水线日志）。只备份数据库、丢了主密钥，凭据就无法解密。用 `OPSFLOW_SECRET_KEY` 环境变量提供主密钥时，把它另外妥善保存。

Compose 内置 MySQL：

```bash
# 备份数据库
docker compose exec -T mysql \
  sh -c 'exec mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --single-transaction opsflow' > opsflow-db-$(date +%Y%m%d).sql

# 备份数据目录
tar czf opsflow-data-$(date +%Y%m%d).tar.gz data/

# 恢复数据库（会覆盖库里的同名表）
docker compose exec -T mysql \
  sh -c 'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD" opsflow' < opsflow-db-YYYYMMDD.sql
```

外部数据库：

```bash
mysqldump -h <主机> -u <账号> -p --single-transaction opsflow > opsflow-db-$(date +%Y%m%d).sql
mysql -h <主机> -u <账号> -p opsflow < opsflow-db-YYYYMMDD.sql
```

恢复时数据库和数据目录要用同一时间的备份，并保证主密钥和备份时一致。

---

## 升级

升级步骤：**备份数据库和 `./data` → 换新版本 → 启动**。新版本的数据库迁移在启动时自动执行；关闭了自动迁移的环境先执行 `scripts/database/migrate.sh`。

```bash
# jar 包：用新版本部署包里的 opsflow.jar 替换旧的（config/、data/ 保留），再重启
./opsflow.sh stop && cp ../opsflow-<新版本>/opsflow.jar ./opsflow.jar && ./opsflow.sh start

# docker 单服务：换镜像版本后重启（也可以直接改脚本开头 OPSFLOW_IMAGE 的默认值）
OPSFLOW_IMAGE=ghcr.io/jiaowc/opsflow:<新版本> ./opsflow-docker.sh restart

# docker-compose 一体：把 .env 里的 OPSFLOW_IMAGE 改成新版本
docker compose pull opsflow && docker compose up -d

# 离线安装包（Docker Compose 单机）：解压新版本的包，在包目录里执行；会先自动备份，出问题用 rollback.sh 回退
sudo ./upgrade.sh             # 安装时用了 --dir 的，这里也加同样的 --dir
```

离线安装包（docker 单服务）的升级和回退步骤见包里 `INSTALL.md` 的「升级」「回退」两节。

不要用 `docker compose down -v` 升级，它会把数据库卷一起删掉。

体验镜像（all-in-one）的数据都在 `/data` 卷里，升级和回退都是保留卷、换镜像重建容器：

```bash
# 备份数据库和数据目录（主密钥在 /data/app）
docker exec opsflow-allinone mysqldump --single-transaction opsflow > opsflow-db-$(date +%Y%m%d).sql
docker cp opsflow-allinone:/data/app ./opsflow-app-$(date +%Y%m%d)

# 换镜像重建（卷不动）；回退时把 <新版本> 换成旧版本
docker stop -t 60 opsflow-allinone && docker rm opsflow-allinone
docker run -d --name opsflow-allinone -p 8080:8080 \
  -v opsflow-allinone-data:/data ghcr.io/jiaowc/opsflow-allinone:<新版本>
```

体验镜像内置 MySQL 8.4：卷里是 MySQL 8.0 的数据时，第一次启动会自动升级，之后**不能再用内置 MySQL 8.0 的镜像打开这个卷**（8.0 打不开 8.4 升级过的数据）。所以换镜像前一定要按上面备份；要退回内置 8.0 的镜像，用它配一个新卷启动，再把备份导入（`docker exec -i opsflow-allinone mysql opsflow < 备份.sql`，注意新卷首次启动会先导入演示数据，可以加 `-e OPSFLOW_DEMO_DATA=false`）。

Kubernetes（Helm）：备份数据库后执行 `helm upgrade`，chart 版本就是程序版本。会先停旧 Pod 再起新 Pod，期间服务不可用、正在执行的流水线会中断：

```bash
helm upgrade opsflow oci://ghcr.io/jiaowc/charts/opsflow --version <新版本> -n opsflow -f my-values.yaml
kubectl -n opsflow rollout status deployment/opsflow --timeout=10m
```

升级后有问题可以 `helm rollback opsflow -n opsflow` 回到上一个版本：数据库迁移只增不改，旧版本程序能在新库结构上启动。个别版本的迁移有不兼容的改动时，[UPGRADE.md](../UPGRADE.md) 里会写明，这种情况要用升级前的数据库备份回退。

用了 chart 内置 MySQL（`mysql.enabled=true`，只用于测试）的：内置 MySQL 是 8.4.13，数据卷从 8.0 升到 8.4 后不能再用 8.0 打开，**不要直接 `helm rollback` 到内置 MySQL 是 8.0 的 revision**（MySQL 会起不来）。这种情况回退程序时改用 `helm upgrade` 指定旧 chart 版本，并保持 MySQL 版本：`--version <旧版本> --set mysql.image.tag=8.4.13`。外部 MySQL 不受影响。

每个版本的行为和接口变化、需要提前处理的事项，见 [UPGRADE.md](../UPGRADE.md)，升级前务必看一遍。

企业版和社区版库结构相同，换镜像即可升级或回退，数据保留。企业版的功能和获取方式见 <https://www.opslink.cn>。

---

## 常见问题

**8080 被占用** — jar 包改 `application.yml` 的 `server.port`（或设环境变量 `SERVER_PORT=18080`）后重启；docker 单服务设 `OPSFLOW_PORT=18080` 后 `restart`；Compose 改 `.env` 里的 `OPSFLOW_PORT` 后重新 `up -d`。

**数据库连接失败** — 看程序日志（jar 包 `logs/app.log`，容器 `docker logs`）里的报错：
- 容器里用了 `127.0.0.1` 连宿主机的库：改成 `host.docker.internal` 或宿主机 IP；
- `application.yml` 里的密码和库里的账号对不上；Compose 的 MySQL 账号只在数据卷第一次创建时按 `.env` 生成，之后改 `.env` 不会改库里的密码；
- 防火墙或云数据库白名单没有放行应用所在的机器。

**健康检查失败** — `docker compose logs opsflow` 看启动日志，确认 MySQL 已 healthy、数据库密码正确；`curl http://127.0.0.1:8080/api/health` 看是哪一项 `DOWN`。

**启动时报有未执行的迁移、拒绝启动** — 设置了 `OPSFLOW_DB_MIGRATE=false`，先执行 `bash scripts/database/migrate.sh --profile=<环境>` 再启动。

**容器内写 `./data` / `./logs` 报权限错误** — 入口脚本会尝试修正属主；仍失败时执行 `mkdir -p data logs && chmod -R a+rwX data logs`。

**凭据在页面上显示为未配置** — 通常是主密钥变了（换了 `OPSFLOW_SECRET_KEY`，或 `./data/secret.key` 丢失、没挂载）。换回原来的主密钥即可；找不回时只能重新录入凭据。

**页面上的写操作都失败，提示来源校验不通过** — 反向代理没有传 `X-Forwarded-Host`，见 [反向代理示例](#反向代理示例nginx)。

## 相关文件

| 文件 | 说明 |
|---|---|
| `deploy/jar/opsflow.sh` | jar 包启停脚本 |
| `deploy/docker/opsflow-docker.sh` | docker 单服务启停脚本 |
| `deploy/compose/` | docker-compose 一体的 `docker-compose.yml` 和 `env.example` |
| `deploy/helm/opsflow/` | Helm chart（⑤），配置项见其中的 README；`deploy/helm/tests/` 是 `scripts/dev/check-helm.sh` 用的测试 values |
| `config/application.yml` | 程序配置，见 [config/README.md](../../config/README.md) |
| `scripts/release/package-deploy.sh` | 生成 Release 上的部署包（CI 发版时调用） |
| `scripts/release/lib-release.sh` | 打包脚本共用的函数（替换默认镜像） |
| `Dockerfile` | 程序镜像，多阶段构建（JDK 17 编译 + JRE 17 运行）。默认在镜像里编译；传 `--build-arg JAR_SOURCE=prebuilt --build-context opsflow-jar=app/target` 时直接用本机打好的 jar（CI 的做法） |
| `Dockerfile.allinone`、`docker-compose.allinone.yml`、`scripts/docker/allinone/` | 体验镜像 |
| `scripts/docker/install-kubectl.sh` | 构建镜像时下载 kubectl 并核对 sha256，版本和校验值只写在这里 |
| `docker-compose.yml` | 开发用：从源码构建程序镜像，连同 MySQL 一起启动 |
