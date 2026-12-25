# OpsFlow 社区版镜像：多阶段构建，源码进镜像内编译，无需本机先 mvn package
#   docker compose up -d --build
#   或：docker build --build-arg OPSFLOW_VERSION="$(cat VERSION)" -t opsflow:"$(cat VERSION)" .
#   多架构：docker buildx build --platform linux/amd64,linux/arm64 -t <镜像名>:<版本> .

# JAR_SOURCE：jar 从哪里来
#   build（默认）：在镜像里用 Maven 编译，源码目录直接 docker build 就能用
#   prebuilt：用现成的 jar，构建命令加 --build-context opsflow-jar=app/target（目录里要有 opsflow.jar），镜像里不再执行 mvn。
#             CI 用这种方式：先在 runner 上用 Maven 本地仓库缓存打好 jar，避免在镜像里重新下载全部依赖被 Maven Central 限流（429）
ARG JAR_SOURCE=build

# ---------- build ----------
# jar 与 CPU 架构无关：多架构构建时固定在构建机本机架构上编译一次，不走模拟
FROM --platform=$BUILDPLATFORM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /build
# Maven 下载遇到 429 / 503 时多重试几次（与 CI 的 test 任务一致）：重试 5 次、间隔 10s 起，只影响下载
ENV MAVEN_OPTS="-Daether.connector.http.retryHandler.count=5 -Daether.connector.http.retryHandler.interval=10000 -Daether.connector.http.retryHandler.serviceUnavailable=429,503"

COPY pom.xml .
COPY core/pom.xml core/
COPY app/pom.xml app/
# 先拉依赖，源码变更时尽量复用层缓存；下载失败直接报错，不拖到下一步
RUN mvn -B -q -DskipTests dependency:go-offline

COPY core/src ./core/src
COPY app/src ./app/src
RUN mvn -B -q -DskipTests package \
    && test -f app/target/opsflow.jar

# ---------- prebuilt ----------
# JAR_SOURCE=prebuilt 时用：opsflow-jar 是构建命令里 --build-context 传入的目录。
# 默认构建用不到这个阶段，BuildKit 会跳过；JAR_SOURCE=prebuilt 却没传 --build-context 时，opsflow-jar 会被当成镜像名去拉取而失败
FROM scratch AS prebuilt
# opsflow-jar 是 --build-context 传入的命名上下文，不是 Dockerfile 里的阶段
# hadolint ignore=DL3022
COPY --from=opsflow-jar opsflow.jar /build/app/target/opsflow.jar

# ---------- jar ----------
# 按 JAR_SOURCE 选上面两个阶段之一（只能引用写在前面的阶段）
# hadolint ignore=DL3006
FROM ${JAR_SOURCE} AS jar

# ---------- kubectl ----------
# 平台直连 K8s 集群时在本机执行 kubectl。版本和 sha256 写在 install-kubectl.sh 里，核对不过就构建失败
# 在构建机本机架构上下载目标架构的文件，不走模拟
FROM --platform=$BUILDPLATFORM eclipse-temurin:17-jre-jammy AS kubectl
ARG TARGETARCH
COPY scripts/docker/install-kubectl.sh /tmp/install-kubectl.sh
RUN bash /tmp/install-kubectl.sh "${TARGETARCH}" /usr/local/bin/kubectl

# ---------- runtime ----------
FROM eclipse-temurin:17-jre-jammy
# 镜像版本标签；构建时传 --build-arg OPSFLOW_VERSION="$(cat VERSION)"，不传为 dev（只影响标签，程序版本来自 pom）
ARG OPSFLOW_VERSION=dev
LABEL maintainer="OpsFlow" \
      app="opsflow" \
      description="DevOps 构建发布平台" \
      org.opencontainers.image.title="opsflow" \
      org.opencontainers.image.description="OpsFlow 社区版：DevOps 构建发布平台" \
      org.opencontainers.image.version="${OPSFLOW_VERSION}" \
      org.opencontainers.image.licenses="AGPL-3.0-only" \
      org.opencontainers.image.source="https://github.com/jiaowc/opsflow"

WORKDIR /app

# 运行用户 opsflow 的 uid/gid 固定为 999（原来由 useradd -r 自动分配，值也是 999）：
# Helm chart 的 runAsUser / fsGroup 和已有数据卷的属主都依赖这个值，换基础镜像时不能变
ARG OPSFLOW_UID=999
# curl 只用于健康检查；git 供平台执行 git ls-remote 取分支 / Tag（通用 Git 组件，以及 GitLab、GitHub 接口失败时的退回）。
# 不固定版本：基础镜像随安全更新变化，固定的版本从源里下架后会导致无法重建
# hadolint ignore=DL3008
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl git \
    && rm -rf /var/lib/apt/lists/* \
    && mkdir -p /app/config /app/logs /app/data \
    && groupadd -r -g "${OPSFLOW_UID}" opsflow \
    && useradd -r -l -u "${OPSFLOW_UID}" -g opsflow -d /app -s /sbin/nologin opsflow \
    && chown -R opsflow:opsflow /app

COPY --from=kubectl /usr/local/bin/kubectl /usr/local/bin/kubectl
COPY --from=jar /build/app/target/opsflow.jar /app/opsflow.jar
COPY --chown=opsflow:opsflow config/ /app/config/
COPY scripts/docker/entrypoint.sh /app/docker-entrypoint.sh
RUN chmod +x /app/docker-entrypoint.sh

ENV TZ=Asia/Shanghai \
    JAVA_OPTS="-Xms256m -Xmx512m"

EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --start-period=45s --retries=8 \
  CMD ["sh", "-c", "curl -fsS http://127.0.0.1:8080/api/health >/dev/null || exit 1"]

# 以 root 进入 entrypoint，修正挂载目录权限后降权为 opsflow
ENTRYPOINT ["/app/docker-entrypoint.sh"]
