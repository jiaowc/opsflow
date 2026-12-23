# OpsFlow __EDITION__离线安装手册（docker 单服务）

本手册适用于 OpsFlow __EDITION__ __VERSION__ docker 单服务离线安装包。安装过程不需要访问外网，也不需要登录任何镜像仓库：镜像就在安装包里。

这种方式只运行一个 OpsFlow 容器，连接你们已有的 MySQL（自建或云数据库）。没有现成 MySQL、希望一键装好数据库的，请改用 Docker Compose 离线安装包（`__PKG_NAME__-__VERSION__-linux-__ARCH__.tar.gz`）。

## 1. 安装包内容

| 文件 | 说明 |
|---|---|
| `images/__APP_FILE__-__VERSION__.tar` | __EDITION__镜像 |
| `opsflow-docker.sh` | 安装、启停脚本 |
| `config/application.yml` | 配置文件：数据库地址、账号、口令等（权限 600） |
<!-- @license-start -->
| `license/` | 放 License 文件 `license.lic`，启动时只读挂到容器里 |
<!-- @license-end -->
| `docs/` | {{L:使用文档：`USAGE.md`（功能说明）、`USAGE-EE.md`（企业版功能）、`LICENSE_IMPORT.md`（License 导入与到期）||使用文档：`USAGE.md`（功能说明）}} |
| `INSTALL.md` | 本手册 |
| `VERSION` | 版本、架构和镜像信息 |
| `SHA256SUMS` | 文件校验和 |

安装包分 `linux-amd64`（x86_64）和 `linux-arm64`（aarch64）两种，请按服务器架构选择（`uname -m` 查看）。

<!-- @license-start -->
License 文件不在安装包里，由我们按客户单独签发。没有 License 时系统可以正常使用社区版功能，企业版功能处于锁定状态。

<!-- @license-end -->
## 2. 环境要求

- Linux 服务器，建议 2 核 CPU、2GB 内存及以上
- Docker 20.10 及以上
- MySQL 8.4 或 8.0（推荐 8.4）：提前建好空库和账号，例如
  ```sql
  CREATE DATABASE opsflow DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
  CREATE USER 'opsflow'@'%' IDENTIFIED BY '<口令>';
  GRANT ALL PRIVILEGES ON opsflow.* TO 'opsflow'@'%';
  ```
  表结构在应用首次启动时自动创建。
- 部署目录所在磁盘剩余 2GB 以上，Docker 数据目录（通常是 `/var/lib/docker`）剩余 2GB 以上
- 访问端口（默认 8080）未被占用
- 用 root 或有 docker 权限的用户执行脚本（下文命令以 `sudo` 为例）

## 3. 安装

```bash
# 1. 校验下载的安装包（{{L:和我们提供的 SHA256 值比对||和 Release 页面上同名 .sha256 文件里的值比对}}）
sha256sum __PKG_NAME__-docker-__VERSION__-linux-__ARCH__.tar.gz

# 2. 解压到部署目录（下文以 /opt 为例），之后数据和日志都在这个目录里
sudo tar -xzf __PKG_NAME__-docker-__VERSION__-linux-__ARCH__.tar.gz -C /opt
cd /opt/__PKG_NAME__-docker-__VERSION__-linux-__ARCH__
sudo sha256sum -c SHA256SUMS --quiet       # 校验包内文件，没有输出就是全部正确

# 3. 配置数据库连接
sudo vi config/application.yml
```

`config/application.yml` 里需要改的是数据库三项：`url`、`username` 把 `${...:默认值}` 冒号后面的默认值换成自己的，`password` 直接写成 `password: 你的口令`。

**注意：容器里的 `127.0.0.1` 是容器自己。** MySQL 装在本机时，地址写宿主机的内网 IP，或写 `host.docker.internal`。

```bash
<!-- @license-start -->
# 4.（可选）放 License，也可以装好后在页面导入
sudo cp /path/to/license.lic license/license.lic

<!-- @license-end -->
# {{L:5||4}}. 安装：从 images/ 导入镜像，创建 data/、logs/，挂载后启动并等待健康检查通过
sudo ./opsflow-docker.sh install
```

可用环境变量调整（写在命令前面，例如 `sudo OPSFLOW_PORT=9080 ./opsflow-docker.sh install`）：

| 变量 | 默认值 | 说明 |
|---|---|---|
| `OPSFLOW_PORT` | `8080` | 访问端口 |
| `OPSFLOW_CONTAINER` | `opsflow` | 容器名 |
| `JAVA_OPTS` | `-Xms256m -Xmx512m` | JVM 参数 |
| `START_TIMEOUT` | `120` | 等待启动成功的秒数 |

改过的变量以后每次 `start`、`restart` 都要带上；也可以直接改 `opsflow-docker.sh` 开头的默认值。

安装完成后用浏览器访问 `http://<服务器 IP>:<端口>`，初始账号 `admin` / `admin`，首次登录会要求修改密码。

部署目录结构：

```
/opt/__PKG_NAME__-docker-__VERSION__-linux-__ARCH__/
├── opsflow-docker.sh
├── config/application.yml   # 数据库连接等配置
<!-- @license-start -->
├── license/                 # License 文件 license.lic（只读挂到容器）
<!-- @license-end -->
├── data/                    # 凭据加密主密钥 secret.key、流水线日志、品牌 Logo 等
├── logs/                    # 应用日志
├── images/                  # 安装包里的镜像，导入后可以删除
├── docs/                    # 使用文档
└── INSTALL.md               # 本手册
```

**重要：`data/secret.key` 是凭据加密主密钥。** 系统里保存的构建节点口令、镜像仓库账号、kubeconfig 等都用它加密。丢失后这些凭据无法解密，只能逐个重新填写。请把 `data/` 和数据库一起纳入备份，并且不要发给他人。

<!-- @license-start -->
## 4. 导入 License

任选一种：

1. 文件方式：把 License 文件放到 `<部署目录>/license/license.lic`，然后重启应用：
   ```bash
   sudo ./opsflow-docker.sh restart
   ```
   启动时会自动导入，日志里有「已从 /app/license/license.lic 导入 License」。
2. 页面方式：用管理员登录，进入「系统设置 → License」，粘贴或上传 License 内容后点「导入 License」。

导入后在「系统设置 → License」页面可以看到客户名称、计划和到期时间。续期或增加功能时，按同样方式导入新的 License 即可。订阅到期后有 7 天宽限期。

<!-- @license-end -->
## {{L:5||4}}. 使用文档

<!-- @license-start -->
功能怎么用见部署目录里的 `docs/`，离线也能直接打开：

| 文件 | 内容 |
|---|---|
| `docs/USAGE.md` | 功能说明：项目与服务、节点和凭据、流水线、权限、Webhook、两步验证等（社区版和企业版通用） |
| `docs/USAGE-EE.md` | 企业版功能：上线任务与审批、飞书等通知集成、单点登录、操作审计、品牌设置、License |
| `docs/LICENSE_IMPORT.md` | License 的导入方式、到期与宽限期、功能码 |
<!-- @license-else -->
功能怎么用（项目与服务、节点和凭据、流水线、权限、Webhook、两步验证等）见部署目录里的 `docs/USAGE.md`，离线也能直接打开。
<!-- @license-end -->

## {{L:6||5}}. 日常运维

在部署目录下执行：

```bash
sudo ./opsflow-docker.sh status     # 查看状态和健康检查
sudo ./opsflow-docker.sh logs       # 查看应用日志（Ctrl+C 退出）
sudo ./opsflow-docker.sh restart    # 重启（改了 config/application.yml 后执行）
sudo ./opsflow-docker.sh stop       # 停止并删除容器，data/ 和 logs/ 保留
sudo ./opsflow-docker.sh start      # 启动
curl -s http://127.0.0.1:8080/api/health   # 健康检查（端口按实际修改）
```

## {{L:7||6}}. 备份

需要备份：数据库、`config/application.yml`、`data/`{{L: 和 `license/`}} 目录。数据库用你们现有的 MySQL 备份方式；文件可以这样打包：

```bash
cd /opt/__PKG_NAME__-docker-__VERSION__-linux-__ARCH__
sudo tar -czf /安全的位置/opsflow-files-$(date +%Y%m%d-%H%M%S).tar.gz config data{{L: license}}
```

备份文件包含数据库口令和主密钥，请保存到安全的位置，并定期复制到其他机器。

## {{L:8||7}}. 升级

1. **先备份**数据库和部署目录（见第 {{L:7||6}} 节）。数据库结构的升级在新版本启动时自动完成，不能自动退回。
2. 校验并解压新版本安装包到临时目录（不要解压到部署目录里），把新的镜像和脚本拷到部署目录（`config/`、`data/`、`logs/`{{L:、`license/`}} 保持不动）：
   ```bash
   cd /opt/__PKG_NAME__-docker-__VERSION__-linux-__ARCH__    # 当前部署目录
   NEW=/tmp/__PKG_NAME__-docker-<新版本>-linux-__ARCH__      # 新版本包解压后的目录
   sudo cp opsflow-docker.sh opsflow-docker.sh.bak-__VERSION__   # 保留旧脚本，回退时用
   sudo rm -rf images && sudo cp -r "$NEW/images" "$NEW/opsflow-docker.sh" .
   sudo rm -rf docs && sudo cp -r "$NEW/docs" "$NEW/INSTALL.md" "$NEW/VERSION" .
   ```
   如果改过旧脚本开头的默认值（端口、内存等），在新的 `opsflow-docker.sh` 里同样改一遍。
3. 导入新镜像并重启：
   ```bash
   sudo ./opsflow-docker.sh load
   sudo ./opsflow-docker.sh restart
   ```

部署目录名里的版本号不影响使用，可以不改。旧版本镜像会保留在本机，用于回退。确认新版本运行正常后，可以删除旧镜像：`sudo docker image rm __APP_REPO__:<旧版本>`。

## {{L:9||8}}. 回退

升级后发现问题需要回到旧版本时：

```bash
sudo ./opsflow-docker.sh stop
# 把数据库恢复到升级前的备份（用你们的 MySQL 恢复方式），然后：
sudo cp opsflow-docker.sh.bak-<旧版本> opsflow-docker.sh
sudo ./opsflow-docker.sh start
```

**升级之后新增或修改的数据会丢失。** 新版本已经改过的数据库结构，旧版本不一定能用，所以必须先恢复数据库。旧版本镜像已经删除时，先用旧版本安装包执行 `sudo docker load -i images/__APP_FILE__-<旧版本>.tar`。

## {{L:10||9}}. 卸载

```bash
cd /opt/__PKG_NAME__-docker-__VERSION__-linux-__ARCH__
sudo ./opsflow-docker.sh stop
sudo docker image rm __APP_REPO__:__VERSION__
```

再删除部署目录即可（**不可恢复**，请先备份 `data/`）。数据库在你们自己的 MySQL 里，不会被删除。

## {{L:11||10}}. 常见问题

**健康检查一直不通过，或容器启动后退出**
执行 `sudo ./opsflow-docker.sh logs` 查看日志。最常见的是连不上数据库：地址写成了 `127.0.0.1`（见第 3 节）、口令不对、MySQL 不允许这台机器连接，或安全组 / 防火墙没放行 3306。

**提示端口被占用**
用 `OPSFLOW_PORT` 换一个端口，或先停掉占用端口的程序（`ss -ltnp | grep :8080` 查看）。

**镜像导入后提示架构不匹配，或容器报 exec format error**
x86_64 服务器用 `linux-amd64` 包，ARM 服务器（如鲲鹏、飞腾、Graviton）用 `linux-arm64` 包。

<!-- @license-start -->
**企业版功能是灰的或提示未开通**
在「系统设置 → License」页面查看 License 状态：未导入、已过期或不包含该功能时，对应功能处于锁定状态。导入新的 License 后立即生效。

<!-- @license-end -->
**换了服务器或重装后，已保存的凭据无法使用**
新环境的 `data/secret.key` 和原来不一致。把原环境的 `data/secret.key` 拷回来后重启应用；原文件丢失时只能在页面上重新填写这些凭据。

**忘记 admin 密码**
{{L:请联系技术支持。||请另一位有用户管理权限（`user:manage`）的管理员在「用户管理」里重置；没有其他管理员时，可以到 GitHub Issues 提问。}}
