# OpsFlow __EDITION__离线安装手册（Docker Compose 单机）

本手册适用于 OpsFlow __EDITION__ __VERSION__ 离线安装包。安装过程不需要访问外网。

## 1. 安装包内容

| 文件 | 说明 |
|---|---|
| `images/__APP_FILE__-__VERSION__.tar` | __EDITION__镜像 |
| `images/mysql-__MYSQL_TAG__.tar` | MySQL __MYSQL_TAG__ 镜像 |
| `docker-compose.yml` | 服务编排 |
| `.env.example` | 配置模板（不含任何口令和密钥） |
| `install.sh` | 首次安装 |
| `upgrade.sh` | 升级（自动备份） |
| `rollback.sh` | 回退到升级前 |
| `lib.sh` | 以上脚本共用的函数 |
| `docs/` | {{L:使用文档：`USAGE.md`（功能说明）、`USAGE-EE.md`（企业版功能）、`LICENSE_IMPORT.md`（License 导入与到期）||使用文档：`USAGE.md`（功能说明）}} |
| `VERSION` | 版本、架构和镜像信息 |
| `SHA256SUMS` | 文件校验和 |

安装包分 `linux-amd64`（x86_64）和 `linux-arm64`（aarch64）两种，请按服务器架构选择（`uname -m` 查看）。

<!-- @license-start -->
License 文件不在安装包里，由我们按客户单独签发。没有 License 时系统可以正常使用社区版功能，企业版功能处于锁定状态。

<!-- @license-end -->
## 2. 环境要求

- Linux 服务器，建议 4 核 CPU、4GB 内存及以上
- Docker 20.10 及以上，Docker Compose v2（`docker compose version` 能正常输出）
- 安装目录所在磁盘剩余 2GB 以上，Docker 数据目录（通常是 `/var/lib/docker`）剩余 4GB 以上；数据库和构建日志会随使用增长，请按实际预留
- 访问端口（默认 8080）未被占用
- 用 root 或有 docker 权限的用户执行脚本（下文命令以 `sudo` 为例）

## 3. 安装

```bash
# 1. 校验下载的安装包（{{L:和我们提供的 SHA256 值比对||和 Release 页面上同名 .sha256 文件里的值比对}}）
sha256sum __PKG_NAME__-__VERSION__-linux-__ARCH__.tar.gz

# 2. 解压并进入目录
tar -xzf __PKG_NAME__-__VERSION__-linux-__ARCH__.tar.gz
cd __PKG_NAME__-__VERSION__-linux-__ARCH__

# 3. 安装{{L:（License 可以现在给，也可以装好后再导入）}}
sudo ./install.sh{{L: --license /path/to/license.lic}}
```

常用参数：

| 参数 | 默认值 | 说明 |
|---|---|---|
| `--dir` | `/opt/__NAME__` | 安装目录，数据、日志、配置都在这里 |
| `--port` | `8080` | 访问端口 |
| `--bind` | `0.0.0.0` | 监听地址；只允许本机反向代理访问时填 `127.0.0.1` |
<!-- @license-start -->
| `--license` | 无 | License 文件路径 |
<!-- @license-end -->

安装脚本会依次：检查 Docker 版本、架构、端口和磁盘 → 校验包内文件 → 导入镜像 → 在安装目录生成 `.env`（随机数据库口令和凭据加密主密钥，权限 600）→ 启动 → 等待健康检查通过。

安装完成后用浏览器访问 `http://<服务器 IP>:<端口>`，初始账号 `admin` / `admin`，首次登录会要求修改密码。

安装目录结构：

```
/opt/__NAME__/
├── docker-compose.yml
├── INSTALL.md        # 本手册
├── docs/             # 使用文档
├── .env              # 数据库口令、凭据加密主密钥（权限 600，务必备份）
<!-- @license-start -->
├── license/          # License 文件 license.lic
<!-- @license-end -->
├── data/             # 品牌 Logo、流水线日志等
├── logs/             # 应用日志
└── backup/           # 升级时自动生成的备份
```

数据库数据保存在 Docker 卷 `__NAME___mysql-data` 中。

**重要：`.env` 里的 `OPSFLOW_SECRET_KEY` 是凭据加密主密钥。** 系统里保存的构建节点口令、镜像仓库账号、kubeconfig 等都用它加密。丢失后这些凭据无法解密，只能逐个重新填写。请把 `.env` 和数据库一起纳入备份，并且不要发给他人。

<!-- @license-start -->
## 4. 导入 License

任选一种：

1. 文件方式：把 License 文件放到 `<安装目录>/license/license.lic`，然后重启应用：
   ```bash
   cd /opt/__NAME__
   sudo docker compose restart opsflow
   ```
   启动时会自动导入，日志里有「已从 /app/license/license.lic 导入 License」。
2. 页面方式：用管理员登录，进入「系统设置 → License」，粘贴或上传 License 内容后点「导入 License」。

导入后在「系统设置 → License」页面可以看到客户名称、计划和到期时间。续期或增加功能时，按同样方式导入新的 License 即可。订阅到期后有 7 天宽限期。

<!-- @license-end -->
## {{L:5||4}}. 使用文档

<!-- @license-start -->
功能怎么用（接入资源、流水线、权限、上线任务与审批、飞书通知、单点登录、品牌、License）见安装包和安装目录里的 `docs/`，离线也能直接打开：

| 文件 | 内容 |
|---|---|
| `docs/USAGE.md` | 功能说明：项目与服务、节点和凭据、流水线、权限、Webhook、两步验证等（社区版和企业版通用） |
| `docs/USAGE-EE.md` | 企业版功能：上线任务与审批、飞书等通知集成、单点登录、操作审计、品牌设置、License |
| `docs/LICENSE_IMPORT.md` | License 的导入方式、到期与宽限期、功能码 |

能访问外网时，也可以在线查看与本版本对应的功能说明：<https://github.com/jiaowc/opsflow/blob/v__VERSION__/docs/USAGE.md>（企业版功能以安装包里的 `docs/USAGE-EE.md` 为准）。文档里指向其他说明的链接是在线地址，离线时打不开可以忽略。
<!-- @license-else -->
功能怎么用（项目与服务、节点和凭据、流水线、权限、Webhook、两步验证等）见安装包和安装目录里的 `docs/USAGE.md`，离线也能直接打开。

能访问外网时，也可以在线查看与本版本对应的功能说明：<https://github.com/jiaowc/opsflow/blob/v__VERSION__/docs/USAGE.md>。文档里指向其他说明的链接是在线地址，离线时打不开可以忽略。
<!-- @license-end -->

## {{L:6||5}}. 日常运维

在安装目录下执行：

```bash
cd /opt/__NAME__
sudo docker compose ps                      # 查看状态
sudo docker compose logs -f --tail 200 opsflow   # 查看应用日志
sudo docker compose restart opsflow         # 重启应用
sudo docker compose stop                    # 停止全部服务
sudo docker compose up -d                   # 启动全部服务
curl -s http://127.0.0.1:8080/api/health    # 健康检查（端口按实际修改）
```

修改 `.env`（例如端口、内存 `JAVA_OPTS`）后执行 `sudo docker compose up -d` 生效。不要修改 `OPSFLOW_SECRET_KEY` 和两个数据库口令。

## {{L:7||6}}. 备份

需要备份三样东西：数据库、`.env`、`data/`{{L: 和 `license/`}} 目录。升级时 `upgrade.sh` 会自动备份；日常备份可参考：

```bash
cd /opt/__NAME__
TS=$(date +%Y%m%d-%H%M%S)
sudo mkdir -p -m 700 backup/manual-$TS
# 数据库（口令从容器环境变量读取，不出现在命令行）
sudo docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump -uroot --single-transaction --routines --triggers --hex-blob --databases opsflow' | gzip | sudo tee backup/manual-$TS/db.sql.gz >/dev/null
# 配置和文件
sudo tar -czf backup/manual-$TS/files.tar.gz .env docker-compose.yml data{{L: license}}
```

备份文件包含数据库口令和主密钥，请保存到安全的位置（权限 700），并定期复制到其他机器。

## {{L:8||7}}. 升级

1. 拿到新版本离线包后，按第 3 节校验并解压（不要解压到安装目录里）。
2. 在新版本包目录执行：
   ```bash
   cd __PKG_NAME__-<新版本>-linux-__ARCH__
   sudo ./upgrade.sh            # 安装目录不是默认值时加 --dir <安装目录>
   ```

升级脚本会依次：停止应用 → 备份数据库和 `.env`、`data/`、{{L:`license/`、}}`docker-compose.yml` 到 `<安装目录>/backup/<时间>-<旧版本>/` → 导入新镜像 → 更新 `docker-compose.yml` 和 `.env` 里的版本号 → 启动 → 等待健康检查通过。数据库结构的升级在应用启动时自动完成。

升级期间服务不可用，通常几分钟。旧版本镜像会保留在本机，用于回退。确认新版本运行正常后，可以删除旧镜像：`sudo docker image rm __APP_REPO__:<旧版本>`。

**原来的 MySQL 是 8.0 的，会一起升到 8.4。** 本包自带的 MySQL 是 `__MYSQL_IMAGE__`，升级脚本开始时会打印提示（不需要确认）。MySQL 第一次启动时自动升级数据卷，**之后不能再用 8.0 打开**；回退时只回退程序，见下一节。8.0 数据卷里的账号是 `mysql_native_password`，`docker-compose.yml` 里的 `--mysql-native-password=ON` 让它们照常登录，不需要改账号。以后要改成 `caching_sha2_password`（MySQL 9.0 删除了这个插件，升 9.x 之前必须改），在安装目录执行（口令取 MySQL 容器自己的环境变量，不出现在命令行）：

```bash
cd /opt/__NAME__
sudo docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -e "
ALTER USER IF EXISTS \"opsflow\"@\"%\" IDENTIFIED WITH caching_sha2_password BY \"$MYSQL_PASSWORD\";
ALTER USER IF EXISTS \"root\"@\"%\" IDENTIFIED WITH caching_sha2_password BY \"$MYSQL_ROOT_PASSWORD\";
ALTER USER IF EXISTS \"root\"@\"localhost\" IDENTIFIED WITH caching_sha2_password BY \"$MYSQL_ROOT_PASSWORD\";
SELECT user, host, plugin FROM mysql.user WHERE user IN (\"root\", \"opsflow\");"'
```

## {{L:9||8}}. 回退

升级失败，或升级后发现问题需要回到旧版本时，在新版本包目录执行：

```bash
sudo ./rollback.sh                         # 使用最近一次升级的备份
sudo ./rollback.sh --backup /opt/__NAME__/backup/<时间>-<旧版本>   # 指定备份
```

回退会停止应用，恢复备份里的 `.env`、`docker-compose.yml`、`data/`{{L:、`license/`}}，把数据库恢复到升级前，再用旧版本启动。**升级之后新增或修改的数据会丢失**；恢复前当前数据库会另存为备份目录里的 `before-rollback-<时间>.sql.gz`。

如果旧版本镜像已经删除，先在旧版本离线包目录执行 `sudo docker load -i images/__APP_FILE__-<旧版本>.tar`。

**升级时 MySQL 从 8.0 升到了 8.4 的**：回退只回退程序，MySQL 保持 8.4（升级过的数据卷 8.0 打不开），数据库从升级前的备份导入 8.4，旧版本程序能正常连接。`rollback.sh` 会自动把恢复出来的 `.env` 里的 `MYSQL_IMAGE` 保持为当前的 8.4，并把恢复出来的 `docker-compose.yml` 里 8.4 不认识的 `--default-authentication-plugin` 换成 `--mysql-native-password=ON`。**要用新版本包里的 `rollback.sh`**，旧版本包里的不会做这一步。

### 把 MySQL 退回 8.0

一般不需要：旧版本程序可以连 8.4。确实要退回时，先按上面用 `rollback.sh` 回到旧版本（这时数据库已经是升级前的备份），再用这份备份导入一个新的 8.0 数据卷。需要旧版本离线包里的 MySQL 镜像（如 `mysql:8.0.46`），本机没有时在旧版本包目录执行 `sudo docker load -i images/mysql-8.0.46.tar`。

```bash
cd /opt/__NAME__
B=backup/<时间>-<旧版本>                  # 升级时的备份目录，里面有 db.sql.gz
# 数据卷的实际名字带项目名前缀，先从 MySQL 容器上读出来
vol="$(sudo docker inspect -f '{{range .Mounts}}{{if eq .Destination "/var/lib/mysql"}}{{.Name}}{{end}}{{end}}' "$(sudo docker compose ps -q mysql)")"
echo "$vol"
sudo docker compose down                  # 不要加 -v
# 升级过的卷先拷一份留底（确认 8.0 恢复无误后再删 ${vol}-84），再删掉原卷，让 8.0 用空卷重新初始化
sudo docker volume create "${vol}-84"
sudo docker run --rm -v "$vol":/from -v "${vol}-84":/to __MYSQL_IMAGE__ sh -c 'cp -a /from/. /to/'
sudo docker volume rm "$vol"
# .env 的 MYSQL_IMAGE 改成 8.0 的镜像；docker-compose.yml 的 --mysql-native-password=ON 改回
# --default-authentication-plugin=mysql_native_password（8.0 不认识前者）
sudo vi .env docker-compose.yml
sudo docker compose up -d mysql           # 8.0 初始化空卷，按 .env 里的口令建账号
gzip -dc "$B/db.sql.gz" | sudo docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot'
sudo docker compose up -d
```

`docker compose up -d mysql` 之后要等 MySQL 初始化完（`sudo docker compose ps` 里 mysql 显示 healthy）再导入。以后再用新版本包升级时，MySQL 会再次升到 8.4。

## {{L:10||9}}. 卸载

```bash
cd /opt/__NAME__
sudo docker compose down                   # 停止并删除容器，数据库卷保留
```

彻底删除（**不可恢复**，请先备份）：

```bash
cd /opt/__NAME__
sudo docker compose down -v                # 同时删除数据库卷
sudo docker image rm __APP_REPO__:__VERSION__ __MYSQL_IMAGE__
cd / && sudo rm -rf /opt/__NAME__
```

## {{L:11||10}}. 常见问题

**安装时提示端口被占用**
用 `--port` 换一个端口，或先停掉占用端口的程序（`ss -ltnp | grep :8080` 查看）。

**提示架构不匹配**
x86_64 服务器用 `linux-amd64` 包，ARM 服务器（如鲲鹏、飞腾、Graviton）用 `linux-arm64` 包。

**健康检查一直不通过**
执行 `sudo docker compose logs --tail 200 opsflow` 查看日志。常见原因：内存不足（调小 `.env` 里的 `JAVA_OPTS` 或增加内存）、数据库没有启动（`sudo docker compose logs mysql`）。

<!-- @license-start -->
**企业版功能是灰的或提示未开通**
在「系统设置 → License」页面查看 License 状态：未导入、已过期或不包含该功能时，对应功能处于锁定状态。导入新的 License 后立即生效。

<!-- @license-end -->
**换了服务器或重装后，已保存的凭据无法使用**
新环境的 `.env` 里 `OPSFLOW_SECRET_KEY` 和原来不一致。把原环境 `.env` 里的 `OPSFLOW_SECRET_KEY` 改回来后重启应用；原值丢失时只能在页面上重新填写这些凭据。

**忘记 admin 密码**
{{L:请联系技术支持。||请另一位有用户管理权限（`user:manage`）的管理员在「用户管理」里重置；没有其他管理员时，可以到 GitHub Issues 提问。}}
<!-- @license-start -->

**从社区版迁移到企业版**
两版数据库结构相同。用社区版的数据库备份导入企业版数据库，并把社区版的凭据加密主密钥（社区版 `data/secret.key` 的内容，或社区版配置的 `OPSFLOW_SECRET_KEY`）填到企业版 `.env` 的 `OPSFLOW_SECRET_KEY`。具体步骤请联系技术支持确认。
<!-- @license-end -->
