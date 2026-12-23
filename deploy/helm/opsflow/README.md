# OpsFlow Helm chart

在 Kubernetes 上部署 OpsFlow（单副本）。安装步骤、从 Docker Compose 迁移、备份和升级见部署文档的 [Kubernetes（Helm）](../../../docs/deployment/DEPLOYMENT.md#kuberneteshelm) 一节。

```bash
helm install opsflow oci://ghcr.io/jiaowc/charts/opsflow --version <版本> -n opsflow -f my-values.yaml
```

要点：

- 固定 1 个副本、`Recreate` 更新，升级时有短暂停机，正在执行的流水线会中断。
- 安装前先建好凭据加密主密钥的 Secret（`secretKey.existingSecret`，必填）；用外部 MySQL 时还要数据库口令的 Secret。缺少时 chart 拒绝渲染。
- 内置 MySQL（`mysql.enabled=true`）只用于测试和体验。
- 默认非 root（uid/gid 999）运行，满足 Pod Security Standards 的 `restricted` 级别。
- values 有 schema 校验，拼错或不存在的配置项会直接报错，不会被静默忽略。

## 配置项

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `image.repository` | `ghcr.io/jiaowc/opsflow` | 镜像地址 |
| `image.tag` | 空（= chart 的 appVersion） | 镜像标签 |
| `image.pullPolicy` | `IfNotPresent` | |
| `imagePullSecrets` | `[]` | 私有镜像仓库的拉取凭据 |
| `timezone` | `Asia/Shanghai` | 容器 `TZ` 和数据库连接的 `serverTimezone` |
| `javaOpts` | `-Xms256m -Xmx512m` | JVM 参数，调大堆时同步调大内存上限 |
| `resources` | 请求 250m / 768Mi，内存上限 1Gi | 不设 CPU 上限 |
| `database.external.host` / `port` / `name` / `username` | 空 / `3306` / `opsflow` / `opsflow` | 外部 MySQL；`mysql.enabled=false` 时 `host`（或 `url`）必填 |
| `database.external.existingSecret` / `passwordKey` | 空 / `db-password` | 数据库口令所在的 Secret 和键名，用外部库时必填 |
| `database.external.params` | `useUnicode=true&characterEncoding=utf8&connectionCollation=utf8mb4_unicode_ci` | 连接参数，`serverTimezone` 自动追加 |
| `database.external.url` | 空 | 非空时整条作为 JDBC 地址，忽略 host/port/name/params |
| `database.migrateOnStartup` | `true` | 启动时自动执行数据库迁移；`false` 时有未执行的迁移就拒绝启动 |
| `secretKey.existingSecret` / `key` | 空 / `secret-key` | **必填**。凭据加密主密钥（Base64 编码的 32 字节）所在的 Secret |
| `webhookSecret.existingSecret` / `key` | 空 / `webhook-secret` | Git Webhook 校验密钥，不设则关闭 Webhook |
| `allowedOrigins` | 空 | 写接口来源校验的对外地址，入口改写 Host 又不传 `X-Forwarded-Host` 时填写 |
| `persistence.enabled` | `true` | `/app/data`（流水线日志、品牌 Logo）用 PVC |
| `persistence.existingClaim` | 空 | 用已有的 PVC |
| `persistence.storageClass` / `accessModes` / `size` | 空 / `[ReadWriteOnce]` / `10Gi` | |
| `persistence.keepOnUninstall` | `true` | 卸载 release 时保留 PVC |
| `persistence.annotations` | `{}` | |
| `logsVolume.sizeLimit` | `2Gi` | `/app/logs`（emptyDir，只放 OOM 堆转储；日志在标准输出） |
| `workspace.persistence.enabled` | `false` | 给本机执行步骤的工作区 `/app/opsflow` 挂 PVC |
| `workspace.persistence.existingClaim` / `storageClass` / `size` | 空 / 空 / `20Gi` | |
| `service.type` / `port` / `annotations` | `ClusterIP` / `8080` / `{}` | |
| `ingress.enabled` / `className` / `annotations` / `hosts` / `tls` | `false` / 空 / `{}` / 示例 / `[]` | `networking.k8s.io/v1` |
| `probes.startup` | 每 10s，失败 30 次 | `/api/health`，首次建库和迁移最长约 5 分钟 |
| `probes.readiness` | 每 10s，失败 3 次 | `/api/health`（含数据库检查） |
| `probes.liveness` | 每 20s，失败 6 次 | 只检查 8080 端口，数据库故障不会触发重启 |
| `terminationGracePeriodSeconds` | `60` | |
| `podSecurityContext` | uid/gid 999、`runAsNonRoot`、`fsGroup` 999、`RuntimeDefault` seccomp | |
| `securityContext` | 禁止提权、去掉全部 capabilities | |
| `serviceAccount.create` / `name` / `annotations` | `false` / 空 / `{}` | |
| `automountServiceAccountToken` | `false` | 应用不访问所在集群的 API |
| `extraEnv` / `extraEnvFrom` | `[]` | 额外的环境变量 |
| `extraVolumes` / `extraVolumeMounts` | `[]` | 额外的卷和挂载（如私有 CA 证书） |
| `podAnnotations` / `podLabels` / `nodeSelector` / `tolerations` / `affinity` | 空 | |
| `mysql.enabled` | `false` | 内置单实例 MySQL，**只用于测试和体验** |
| `mysql.image.repository` / `tag` | `mysql` / `8.4.13` | |
| `mysql.database` / `username` | `opsflow` / `opsflow` | |
| `mysql.auth.existingSecret` | 空 | 留空时随机生成口令并保存在 Secret `<release>-mysql`（升级沿用，卸载保留）；指定时需含 `mysql-root-password`、`mysql-password` |
| `mysql.persistence.storageClass` / `size` | 空 / `8Gi` | |
| `mysql.resources` | 请求 250m / 512Mi，内存上限 1Gi | |
| `mysql.podSecurityContext` / `securityContext` | 同应用，uid/gid 999 | |

## 开发

```bash
scripts/dev/check-helm.sh     # lint、各组测试 values 渲染、预期失败的配置、restricted 检查；装了 kubeconform 时再做 API schema 校验
```

测试用的 values 在 [deploy/helm/tests](../tests/)，`values-fail-*.yaml` 是预期渲染失败的配置。chart 的 `version` 和 `appVersion` 与程序版本一致，发版时和 pom 一起改，打 tag 时 CI 会校验。
