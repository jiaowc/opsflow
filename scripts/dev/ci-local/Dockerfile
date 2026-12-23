# 本地按 CI 环境跑测试用的镜像（scripts/dev/ci-local.sh 构建和使用，不发布）
# 对齐 .github/workflows/ci.yml 和 ee/repo/.github/workflows/ci.yml 的 ubuntu-latest runner：
#   amd64、Ubuntu 24.04、Node 24、Temurin JDK 17 + Maven、google-chrome（stable）、shellcheck，以 uid 1001 运行
# 版本号都写死在下面；改了任何一行，ci-local.sh 会按新的内容哈希重新构建
#
# Chrome 不能写死版本：Google 官方源只保留当前 stable，固定的版本下架后就装不上了。
# 实际装上的版本在构建时写进 /etc/opsflow-ci-local/versions，跑测试时也会打印在输出第一行。

# 平台固定为 linux/amd64：由 ci-local.sh 的 docker build --platform linux/amd64 指定（hadolint DL3029 不建议写在 FROM 上）
FROM ubuntu:noble-20261110.1

ARG NODE_VERSION=24.23.0
ARG NODE_SHA256=2fc22187ff0f84142061112bb34fa8e1f5161172f0735b8aa98ba45917fa2369
ARG JDK_VERSION=17.0.21.1+2
ARG JDK_URL=https://github.com/adoptium/temurin17-binaries/releases/download/jdk-17.0.21.1%2B2/OpenJDK17U-jdk_x64_linux_hotspot_17.0.21.1_2.tar.gz
ARG JDK_SHA256=0b0ac5eab6db6abaec68c9913bcddb31321e5da411c45073d520d9c125e6f7b4
ARG MAVEN_VERSION=3.9.16
ARG MAVEN_SHA512=831a8591fe20c8243b1dbe7d71e3244f31d1665b0804b2e825e38cbbe5ce0cafb8338851f90780735568773e0a6cd07bbec107cda0b896b008b861075358b6f6

LABEL org.opencontainers.image.title="opsflow-ci-local" \
      org.opencontainers.image.description="OpsFlow 本地按 CI 环境跑测试（scripts/dev/ci-local.sh）"

SHELL ["/bin/bash", "-o", "pipefail", "-c"]

ENV LANG=C.UTF-8 \
    DEBIAN_FRONTEND=noninteractive

# 系统包不固定版本：Ubuntu 源只保留最新的安全更新版本，固定的版本下架后会导致无法重建（与仓库根目录 Dockerfile 的做法一致）
# hadolint ignore=DL3008
RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl gnupg xz-utils git rsync shellcheck \
    && install -d -m 0755 /etc/apt/keyrings \
    && curl -fsSL https://dl.google.com/linux/linux_signing_key.pub | gpg --dearmor -o /etc/apt/keyrings/google-chrome.gpg \
    && echo "deb [arch=amd64 signed-by=/etc/apt/keyrings/google-chrome.gpg] https://dl.google.com/linux/chrome/deb/ stable main" \
        > /etc/apt/sources.list.d/google-chrome.list \
    && apt-get update \
    && apt-get install -y --no-install-recommends google-chrome-stable \
    && rm -rf /var/lib/apt/lists/*

# Node、JDK、Maven 用官方二进制包，写死版本并校验
RUN curl -fsSLo /tmp/node.tar.xz "https://nodejs.org/dist/v${NODE_VERSION}/node-v${NODE_VERSION}-linux-x64.tar.xz" \
    && echo "${NODE_SHA256}  /tmp/node.tar.xz" | sha256sum -c - \
    && tar -xJf /tmp/node.tar.xz -C /usr/local --strip-components=1 --no-same-owner \
    && curl -fsSLo /tmp/jdk.tar.gz "${JDK_URL}" \
    && echo "${JDK_SHA256}  /tmp/jdk.tar.gz" | sha256sum -c - \
    && mkdir -p /opt/java/openjdk \
    && tar -xzf /tmp/jdk.tar.gz -C /opt/java/openjdk --strip-components=1 --no-same-owner \
    && curl -fsSLo /tmp/maven.tar.gz "https://archive.apache.org/dist/maven/maven-3/${MAVEN_VERSION}/binaries/apache-maven-${MAVEN_VERSION}-bin.tar.gz" \
    && echo "${MAVEN_SHA512}  /tmp/maven.tar.gz" | sha512sum -c - \
    && mkdir -p /opt/maven \
    && tar -xzf /tmp/maven.tar.gz -C /opt/maven --strip-components=1 --no-same-owner \
    && rm -f /tmp/node.tar.xz /tmp/jdk.tar.gz /tmp/maven.tar.gz

ENV JAVA_HOME=/opt/java/openjdk \
    MAVEN_HOME=/opt/maven \
    PATH=/opt/java/openjdk/bin:/opt/maven/bin:${PATH} \
    CHROME_BIN=/usr/local/bin/chrome-ci

# 容器里没有 Chrome 沙箱需要的 user namespace，所以加 --no-sandbox（非 root 时 browser.js 不会自动加，
# 不加会报 Zygote cannot be disabled if sandbox is enabled）；--disable-gpu 等几项是 amd64 模拟下 GPU 进程起不来时需要的，不影响排版
COPY <<'EOF' /usr/local/bin/chrome-ci
#!/bin/sh
exec /usr/bin/google-chrome --no-sandbox --disable-gpu --disable-dev-shm-usage --no-zygote "$@"
EOF

# 与 GitHub runner 一样用 uid 1001 的普通用户；.m2 目录预先建好，具名 volume 首次挂载时沿用这里的属主
RUN chmod 0755 /usr/local/bin/chrome-ci \
    && useradd -m -u 1001 -s /bin/bash runner \
    && install -d -o runner -g runner /home/runner/.m2/repository \
    && mkdir -p /etc/opsflow-ci-local \
    && { echo "ubuntu $(sed -n 's/^VERSION=//p' /etc/os-release | tr -d '"')"; \
         echo "node $(node --version)"; \
         echo "java $(java -version 2>&1 | head -n 1)"; \
         echo "maven $(mvn -v | head -n 1)"; \
         echo "chrome $(/usr/bin/google-chrome --version)"; \
         echo "shellcheck $(shellcheck --version | sed -n 's/^version: //p')"; \
       } > /etc/opsflow-ci-local/versions

USER runner
WORKDIR /home/runner
