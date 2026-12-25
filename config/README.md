# 配置说明

OpsFlow **只有一个配置文件** `config/application.yml`（入库），jar 里不包含 `application*.yml`。
一个 jar 适用所有环境，环境差异全部用环境变量或命令行参数注入，没有按环境区分的 `application-<profile>.yml`。

- **数据库等敏感项**：不要写进仓库里的这份文件。部署时写进部署目录的 `config/application.yml`（jar 包、docker 单服务，权限 600），或用环境变量 `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` 注入（compose、从源码运行）。
- **其他配置项**：直接改 `application.yml`，或用环境变量 / 命令行参数覆盖（Spring Boot 宽松绑定，如 `server.port` 对应 `SERVER_PORT`、`--server.port=18080`）。
- 加载优先级（低 → 高）：`application.yml` → 环境变量 → 命令行参数。
- **从源码运行时必须在项目根目录下启动**（容器里是 `/app`）：Spring Boot 从当前工作目录的 `config/` 读取配置；jar 包部署由 `opsflow.sh` 指定配置文件位置，不受这条限制。IDE 中运行时工作目录也要设为项目根目录（IDEA 默认即是）。

> `config/application-<profile>.yml`（如 `application-dev.yml`）不会被读取：启动时 `config/` 下有这类文件会打 WARN 提示，把里面的配置写进 `application.yml` 或改用环境变量。
> `SPRING_PROFILES_ACTIVE` 可以设置，但不对应任何配置文件。

**自己加 Spring Boot 的配置项**（`spring.*`、`server.*`、`logging.*`）：键名按 Spring Boot 4 写，已改名或删除的旧键不生效，也不报错，可以对照官方迁移指南 [3.0](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-3.0-Migration-Guide)、[4.0](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide) 检查。程序内置了几个默认值，优先级最低，在 `application.yml` 或环境变量里写了同名键时以你写的为准：

| 内置默认值 | 作用 |
|------|------|
| `spring.jackson.use-jackson2-defaults=true` | 接口 JSON 的日期写成字符串、未知字段不报错等。改了会影响接口输出，一般不要改 |
| `logging.pattern.dateformat=yyyy-MM-dd HH:mm:ss.SSS` | 日志时间格式，如 `2026-01-02 03:04:05.120` |
| `logging.include-application-name=false` | 日志每行不带应用名 |

## 数据库连接

| 变量 | 说明 |
|------|------|
| `DB_URL` | JDBC 地址，默认 `jdbc:mysql://127.0.0.1:3306/opsflow?...` |
| `DB_USERNAME` | 用户名，默认 `root` |
| `DB_PASSWORD` | 密码，必填 |
| `OPSFLOW_DB_MIGRATE` | 启动时是否自动执行数据库迁移，默认 `true`。设为 `false` 时启动不改库，有未执行的迁移就拒绝启动，需先执行 `scripts/database/migrate.sh` |

数据库脚本（`scripts/database/migrate.sh` 等）与应用使用同一套规则解析连接（环境变量 > `application.yml` 默认值），见 `scripts/database/db_env.sh`。

## 快速开始

```bash
export DB_PASSWORD='你的库密码'          # 库不在本机时再设 DB_URL、DB_USERNAME
mvn clean package -DskipTests
java -jar app/target/opsflow.jar         # 在项目根目录执行
```

## 服务器 / 容器 / K8s

- **jar 包**：部署包里配置放在 `config/application.yml`（和 `opsflow.jar`、`opsflow.sh` 同在部署目录下），`opsflow.sh` 启动时用 `--spring.config.location` 指向它；数据库连接直接写在这个文件里（权限 600），也可以用环境变量覆盖。见 [部署文档「jar 包」](../docs/deployment/DEPLOYMENT.md#jar-包)。
- **docker 单服务**：`opsflow-docker.sh` 把部署目录的 `config/application.yml` 只读挂载到容器的 `/app/config/application.yml`（替换镜像里自带的那份）。容器内访问宿主机 MySQL 用宿主机 IP 或 `host.docker.internal`。
- **docker-compose / 自己 docker run**：镜像里自带 `config/application.yml`，数据库连接用 `-e DB_URL=...` 等环境变量传入。
- **K8s**：普通配置放 ConfigMap，`DB_PASSWORD` 放 Secret，均以环境变量注入。

## 流水线

| 变量 | 说明 |
|------|------|
| `OPSFLOW_PIPELINE_ALLOW_LOCAL_EXECUTION` | 对应 `opsflow.pipeline.allow-local-execution`。流水线模版没选构建 / 部署节点时是否在 OpsFlow 本机执行，默认 `false`：步骤直接失败并提示去模版里选节点；设为 `true` 时构建命令在本机执行，部署类步骤用最新一条 K8s 组件从平台直连集群。集群设置了连接方式（直连 / 通过代理节点）时，部署类步骤按连接方式执行，不受它影响 |
| `OPSFLOW_PIPELINE_STEP_DEFAULT_TIMEOUT_SECONDS` | 对应 `opsflow.pipeline.step-default-timeout-seconds`。步骤没填超时时用的默认超时（秒），默认 `3600`（1 小时）：新建步骤定义时超时留空就按它保存，步骤定义里没有超时的也按它执行。已填了超时的步骤（步骤定义或流水线模版里覆盖的）按填的值，不受影响；小于 1 时按 3600 |

## 外部登录（OIDC）

身份源（Issuer、Client ID、Client Secret 等）在「系统设置 → 登录方式 → OIDC」页面维护，存数据库，Client Secret 用下面的主密钥加密。下面几项都有默认值，一般不用改；改时写进 `application.yml` 的 `opsflow:` 下，或用环境变量 / 命令行参数覆盖（如 `--opsflow.auth.external.http-read-timeout-ms=20000`）。

| 配置项 | 默认值 | 说明 |
|------|------|------|
| `opsflow.auth.external.state-ttl-seconds` | `300` | 从点登录按钮到身份提供方回调的有效期，秒；超时要重新登录。自助绑定的有效期固定 5 分钟 |
| `opsflow.auth.external.clock-skew-seconds` | `60` | 校验 ID Token 过期时间（`exp`、`iat`）时允许的时钟偏差，秒 |
| `opsflow.auth.external.http-connect-timeout-ms` | `5000` | 访问身份提供方（发现文档、JWKS、令牌、UserInfo）的连接超时，毫秒 |
| `opsflow.auth.external.http-read-timeout-ms` | `10000` | 访问身份提供方的读取超时，毫秒 |
| `opsflow.auth.external.metadata-cache-seconds` | `3600` | 发现文档和 JWKS 在内存里缓存的时间，秒；ID Token 用了缓存里没有的密钥（身份提供方轮换了密钥）时会立即重新读 JWKS |

平台要能从服务器访问身份提供方的地址（换令牌、读 JWKS 是服务器发起的）；浏览器只跳转授权页和回调地址。

## 上线任务与配置中心（企业版）

只有企业版用到，社区版里设置了也不起作用。都有默认值，一般不用改；改时写进 `application.yml` 的 `opsflow:` 下，或用环境变量 / 命令行参数覆盖（如 `--opsflow.config-center.read-timeout-ms=20000`）。

| 配置项 | 默认值 | 说明 |
|------|------|------|
| `opsflow.config-center.connect-timeout-ms` | `5000` | 连接配置中心（Nacos、Apollo Portal）的连接超时，毫秒 |
| `opsflow.config-center.read-timeout-ms` | `10000` | 调用配置中心接口的读取超时，毫秒 |
| `opsflow.deploy.cd-resume-interval-ms` | `60000` | 上线任务兜底巡检的间隔，毫秒；配置项执行、回滚中途重启后的收敛也由这个巡检处理 |
| `opsflow.deploy.config-rollback-grace-ms` | `120000` | 配置项「回滚中」超过这么久、且本实例没在回滚时，巡检才按线上内容收敛，毫秒。不要设得比一次回滚的耗时还短 |

## 凭据加密主密钥

钥匙串、组件认证信息、节点 SSH 密码/私钥、LDAP 绑定密码、RADIUS 共享密钥、OIDC Client Secret 以 AES-256-GCM 加密存库，主密钥按以下顺序取得：

1. 环境变量 `OPSFLOW_SECRET_KEY`：Base64 编码的 32 字节，可用 `openssl rand -base64 32` 生成；
2. 密钥文件 `OPSFLOW_SECRET_KEY_FILE`（默认 `./data/secret.key`，相对启动目录）：不存在时首次启动自动生成，权限 600。

- 多实例或 K8s 部署请显式设置 `OPSFLOW_SECRET_KEY`（放 Secret），所有实例必须一致；
- 主密钥丢失或更换后，已保存的凭据无法解密（页面上显示为未配置），只能重新录入，请与数据库一起备份；
