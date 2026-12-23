#!/usr/bin/env bash
# 检查离线安装包脚本 scripts/release/package-offline.sh（需要 Docker，经典镜像存储）：
#   - 默认（社区版）：compose / docker 两种包的包名、文件清单、权限；包里的镜像保留源镜像的标签；
#     不带 License 目录、挂载和说明；模板占位符和条件标记都已清除
#   - --license 等发行版参数：项目名、包名、镜像本地标签、License 段落和目录都按参数生成；--docs-hook 能往 docs/ 加文档
#   - compose 包的 MySQL：只接受 8.4 的小版本；compose 打开 --mysql-native-password=ON、不带 8.4 已删除的
#     --default-authentication-plugin；lib.sh 跨 MySQL 大版本升级时提示、回退时保留新的 MySQL（单向，不能退回 8.0）
#   - 生成的脚本 bash -n 通过（有 shellcheck 时再跑 shellcheck）；有 docker compose 时校验 compose 文件能正常解析
# 用本机架构的空镜像（FROM scratch，带版本标签）代替真实镜像，不联网。CI 的 lint 阶段运行。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
PKG="${ROOT}/scripts/release/package-offline.sh"
VERSION="$(tr -d '[:space:]' < "${ROOT}/VERSION")"
TMP="$(mktemp -d)"
APP_IMAGE="pkgcheck/opsflow:${VERSION}"
MYSQL_IMAGE="pkgcheck/mysql:8.4.99"
cleanup() {
    rm -rf "${TMP}"
    docker image rm "${APP_IMAGE}" "${MYSQL_IMAGE}" "pkgcheck-acme:${VERSION}" >/dev/null 2>&1 || true
}
trap cleanup EXIT

fail() { echo "失败：$*" >&2; exit 1; }
ok() { echo "  通过：$*"; }

command -v docker >/dev/null 2>&1 && docker info >/dev/null 2>&1 || fail "需要能连接的 Docker"
case "$(docker info --format '{{.Architecture}}')" in
    x86_64|amd64) ARCH=amd64 ;;
    aarch64|arm64) ARCH=arm64 ;;
    *) fail "不支持的架构：$(docker info --format '{{.Architecture}}')" ;;
esac

# 空镜像：只有一个文件和版本标签，几 KB，打包很快
mkdir -p "${TMP}/img"
echo "pkgcheck" > "${TMP}/img/f.txt"
printf 'FROM scratch\nCOPY f.txt /f.txt\nLABEL org.opencontainers.image.version=%s\n' "${VERSION}" > "${TMP}/img/Dockerfile.app"
printf 'FROM scratch\nCOPY f.txt /f.txt\n' > "${TMP}/img/Dockerfile.db"
docker build -q --platform "linux/${ARCH}" -f "${TMP}/img/Dockerfile.app" -t "${APP_IMAGE}" "${TMP}/img" >/dev/null
docker build -q --platform "linux/${ARCH}" -f "${TMP}/img/Dockerfile.db" -t "${MYSQL_IMAGE}" "${TMP}/img" >/dev/null

# 解开一个包，输出解开后的目录
unpack() {
    local out="$1" name="$2"
    [ -f "${out}/${name}.tar.gz" ] || fail "没有生成 ${name}.tar.gz"
    [ -f "${out}/${name}.tar.gz.sha256" ] || fail "没有生成 ${name}.tar.gz.sha256"
    (cd "${out}" && shasum -a 256 -c "${name}.tar.gz.sha256" >/dev/null 2>&1) || fail "${name}.tar.gz.sha256 校验不通过"
    mkdir -p "${out}/x"
    tar -C "${out}/x" -xzf "${out}/${name}.tar.gz"
    echo "${out}/x/${name}"
}

# 包内文件清单（不含 images/ 里的 tar 名以外的内容），排好序
file_list() {
    (cd "$1" && find . -type f | sed 's#^\./##' | LC_ALL=C sort | tr '\n' ' ')
}

# 模板占位符、条件标记不能留在包里
no_leftovers() {
    local dir="$1" hits
    hits="$(grep -rnIE --exclude-dir=images '__[A-Z][A-Z_]*__|\{\{L:|@license-(start|else|end)' "${dir}" || true)"
    [ -z "${hits}" ] || { echo "${hits}" >&2; fail "${dir} 里有没替换的占位符或条件标记"; }
}

# 包里镜像 tar 的标签
image_tags() {
    tar -xOf "$1" manifest.json | tr -d ' \n' | grep -oE '"RepoTags":\[[^]]*\]'
}

# 生成的 shell 脚本语法正确
check_scripts() {
    local dir="$1" f
    for f in "${dir}"/*.sh; do
        bash -n "${f}" || fail "${f} 语法错误"
    done
    if command -v shellcheck >/dev/null 2>&1; then
        (cd "${dir}" && shellcheck -x -S warning ./*.sh) || fail "${dir} 里的脚本 shellcheck 不通过"
    fi
}

# compose 文件能被 docker compose 正常解析（没有 docker compose 时跳过）
compose_config() {
    local dir="$1"
    if ! docker compose version >/dev/null 2>&1; then
        echo "  跳过：本机没有 docker compose，不校验 compose 文件解析"
        return 0
    fi
    sed -e 's/^MYSQL_ROOT_PASSWORD=$/MYSQL_ROOT_PASSWORD=x/' -e 's/^MYSQL_PASSWORD=$/MYSQL_PASSWORD=x/' \
        -e 's/^OPSFLOW_SECRET_KEY=$/OPSFLOW_SECRET_KEY=x/' "${dir}/.env.example" > "${dir}/.env"
    (cd "${dir}" && docker compose config --quiet) || fail "${dir}/docker-compose.yml 不能被 docker compose 解析"
    (cd "${dir}" && docker compose config) > "${TMP}/resolved.yml"
    rm -f "${dir}/.env"
}

# 先试 GNU stat：GNU 的 -f 是「文件系统信息」，先试 BSD 写法会把文件系统信息混进结果（与 deploy/jar/opsflow.sh 相同的顺序）
mode_of() { stat -c '%a' "$1" 2>/dev/null || stat -f '%Lp' "$1"; }

# ---------- 默认参数（社区版） ----------
echo "== 默认参数（社区版）：compose"
out="${TMP}/ce"
bash "${PKG}" "${VERSION}" "${ARCH}" --mode compose --image "${APP_IMAGE}" --mysql-image "${MYSQL_IMAGE}" --out "${out}" >/dev/null
dir="$(unpack "${out}" "opsflow-offline-${VERSION}-linux-${ARCH}")"
want=".env.example INSTALL.md SHA256SUMS VERSION docker-compose.yml docs/USAGE.md images/mysql-8.4.99.tar images/opsflow-${VERSION}.tar install.sh lib.sh rollback.sh upgrade.sh "
[ "$(file_list "${dir}")" = "${want}" ] || fail "社区版 compose 包文件清单不对：$(file_list "${dir}")"
[ "$(mode_of "${dir}/install.sh")" = 755 ] && [ "$(mode_of "${dir}/lib.sh")" = 644 ] || fail "社区版 compose 包脚本权限不对"
image_tags "${dir}/images/opsflow-${VERSION}.tar" | grep -qF "\"${APP_IMAGE}\"" || fail "包里的程序镜像没有保留源镜像标签 ${APP_IMAGE}"
grep -qx "APP_IMAGE=${APP_IMAGE}" "${dir}/VERSION" || fail "VERSION 里的 APP_IMAGE 不对"
grep -qx 'name: opsflow' "${dir}/docker-compose.yml" || fail "社区版 compose 项目名应为 opsflow"
grep -qF "image: pkgcheck/opsflow:\${OPSFLOW_VERSION:?" "${dir}/docker-compose.yml" || fail "社区版 compose 的程序镜像应为源镜像仓库"
grep -qx 'DEFAULT_DIR="/opt/opsflow"' "${dir}/lib.sh" || fail "社区版默认安装目录应为 /opt/opsflow"
grep -q 'OpsFlow 社区版' "${dir}/INSTALL.md" || fail "社区版手册里没有产品名 OpsFlow 社区版"
hits="$(grep -rniI --exclude-dir=images --exclude-dir=docs 'license' "${dir}" || true)"
[ -z "${hits}" ] || { echo "${hits}" >&2; fail "社区版包里出现 License 内容"; }
grep -q 'USAGE-EE\|LICENSE_IMPORT' "${dir}/docs/USAGE.md" && fail "社区版 USAGE.md 不应指向企业版文档"
grep -qE '^      - --mysql-native-password=ON$' "${dir}/docker-compose.yml" || fail "compose 的 MySQL 要打开 --mysql-native-password=ON"
grep -q 'default-authentication-plugin' "${dir}/docker-compose.yml" && fail "compose 不能再带 --default-authentication-plugin（8.4 已删除）"
no_leftovers "${dir}"
check_scripts "${dir}"
compose_config "${dir}"
ok "社区版 compose 包"

echo "== MySQL 跨大版本（lib.sh）"
lib="${dir}/lib.sh"
(
    set +u
    # shellcheck source=/dev/null
    . "${lib}"
    set -u
    [ "$(mysql_series mysql:8.4.13)" = 8.4 ] || fail "mysql_series mysql:8.4.13 应为 8.4"
    [ "$(mysql_series registry.example.com:5000/mysql:8.0.46)" = 8.0 ] || fail "带端口的仓库地址应取标签里的系列"
    [ -z "$(mysql_series mysql)" ] || fail "没有标签时 mysql_series 应为空"
    notice="$(mysql_upgrade_notice mysql:8.0.46 mysql:8.4.13 2>&1)"
    for word in 8.0 8.4 不能; do
        echo "${notice}" | grep -qF "${word}" || fail "8.0 → 8.4 升级应提示不能退回：${notice}"
    done
    [ -z "$(mysql_upgrade_notice mysql:8.4.12 mysql:8.4.13 2>&1)" ] || fail "同一系列升级不应提示"
    [ -z "$(mysql_upgrade_notice '' mysql:8.4.13 2>&1)" ] || fail "读不到原来的 MySQL 时不应提示"

    # 回退：备份里的 .env 和 compose 用的是 MySQL 8.0（镜像和启动参数），当前是 8.4
    w="${TMP}/rb"
    mkdir -p "${w}"
    printf 'OPSFLOW_VERSION=0.0.1\nMYSQL_IMAGE=mysql:8.0.46\nMYSQL_PASSWORD=x\n' > "${w}/.env"
    chmod 600 "${w}/.env"
    printf 'services:\n  mysql:\n    command:\n      - --character-set-server=utf8mb4\n      - --default-authentication-plugin=mysql_native_password\n' > "${w}/docker-compose.yml"
    chmod 644 "${w}/docker-compose.yml"
    keep_mysql_on_rollback "${w}/.env" "${w}/docker-compose.yml" mysql:8.4.13 >/dev/null || fail "8.4 → 8.0 回退应保留 8.4"
    grep -qx 'MYSQL_IMAGE=mysql:8.4.13' "${w}/.env" || fail "回退后 .env 的 MYSQL_IMAGE 应保留 mysql:8.4.13"
    grep -qx 'OPSFLOW_VERSION=0.0.1' "${w}/.env" || fail "回退不应改 OPSFLOW_VERSION"
    grep -q 'default-authentication-plugin' "${w}/docker-compose.yml" && fail "回退后的 compose 不能再带 --default-authentication-plugin"
    grep -qx '      - --mysql-native-password=ON' "${w}/docker-compose.yml" || fail "回退后的 compose 应打开 --mysql-native-password=ON"
    [ "$(mode_of "${w}/.env")" = 600 ] && [ "$(mode_of "${w}/docker-compose.yml")" = 644 ] || fail "回退调整后文件权限变了"
    printf 'MYSQL_IMAGE=mysql:8.4.12\n' > "${w}/.env"
    cp "${w}/docker-compose.yml" "${w}/compose.before"
    if keep_mysql_on_rollback "${w}/.env" "${w}/docker-compose.yml" mysql:8.4.13 >/dev/null; then
        fail "同一系列回退不应调整"
    fi
    grep -qx 'MYSQL_IMAGE=mysql:8.4.12' "${w}/.env" || fail "同一系列回退不应改 MYSQL_IMAGE"
    cmp -s "${w}/compose.before" "${w}/docker-compose.yml" || fail "同一系列回退不应改 compose"
)
ok "跨大版本升级提示、回退保留新的 MySQL"

echo "== 默认参数（社区版）：docker 单服务"
bash "${PKG}" "${VERSION}" "${ARCH}" --mode docker --image "${APP_IMAGE}" --out "${out}" >/dev/null
dir="$(unpack "${out}" "opsflow-offline-docker-${VERSION}-linux-${ARCH}")"
want="INSTALL.md SHA256SUMS VERSION config/application.yml docs/USAGE.md images/opsflow-${VERSION}.tar opsflow-docker.sh "
[ "$(file_list "${dir}")" = "${want}" ] || fail "社区版 docker 包文件清单不对：$(file_list "${dir}")"
[ ! -e "${dir}/license" ] || fail "社区版 docker 包不应带 license/ 目录"
[ "$(mode_of "${dir}/config/application.yml")" = 600 ] || fail "config/application.yml 权限应为 600"
grep -qF "\${OPSFLOW_IMAGE:-${APP_IMAGE}}" "${dir}/opsflow-docker.sh" || fail "opsflow-docker.sh 的默认镜像应为 ${APP_IMAGE}"
hits="$(grep -rniI --exclude-dir=images --exclude-dir=docs --exclude=opsflow-docker.sh 'license' "${dir}" || true)"
[ -z "${hits}" ] || { echo "${hits}" >&2; fail "社区版 docker 包里出现 License 内容"; }
no_leftovers "${dir}"
ok "社区版 docker 单服务包"

# ---------- 带 License 的发行版 ----------
echo "== --license 等发行版参数"
out="${TMP}/acme"
cat > "${TMP}/hook.sh" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
printf '# 扩展文档 %s\n' "$2" > "$1/EXTRA.md"
EOF
common=(--name pkgcheck-acme --pkg-name pkgcheck-acme --edition 测试版 --local-repo pkgcheck-acme --license --docs-hook "${TMP}/hook.sh")
bash "${PKG}" "${VERSION}" "${ARCH}" --mode compose --image "${APP_IMAGE}" --mysql-image "${MYSQL_IMAGE}" "${common[@]}" --out "${out}" >/dev/null
dir="$(unpack "${out}" "pkgcheck-acme-${VERSION}-linux-${ARCH}")"
[ -f "${dir}/images/pkgcheck-acme-${VERSION}.tar" ] || fail "镜像文件名应为 pkgcheck-acme-${VERSION}.tar"
image_tags "${dir}/images/pkgcheck-acme-${VERSION}.tar" | grep -qF "\"pkgcheck-acme:${VERSION}\"" || fail "包里的程序镜像应打成本地标签 pkgcheck-acme:${VERSION}"
grep -qx 'name: pkgcheck-acme' "${dir}/docker-compose.yml" || fail "compose 项目名应为 pkgcheck-acme"
grep -qF './license:/app/license:ro' "${dir}/docker-compose.yml" || fail "带 License 的 compose 应挂载 license/"
grep -q -- '--license' "${dir}/install.sh" || fail "带 License 的 install.sh 应支持 --license"
grep -qx 'DEFAULT_DIR="/opt/pkgcheck-acme"' "${dir}/lib.sh" || fail "默认安装目录应为 /opt/pkgcheck-acme"
grep -q 'OpsFlow 测试版' "${dir}/INSTALL.md" || fail "手册里没有产品名 OpsFlow 测试版"
grep -q '导入 License' "${dir}/INSTALL.md" || fail "带 License 的手册应有导入 License 一节"
[ -f "${dir}/docs/EXTRA.md" ] || fail "--docs-hook 没有生效"
no_leftovers "${dir}"
check_scripts "${dir}"
compose_config "${dir}"
bash "${PKG}" "${VERSION}" "${ARCH}" --mode docker --image "${APP_IMAGE}" "${common[@]}" --out "${out}" >/dev/null
dir="$(unpack "${out}" "pkgcheck-acme-docker-${VERSION}-linux-${ARCH}")"
[ -d "${dir}/license" ] || fail "带 License 的 docker 包应有 license/ 目录"
grep -qF "\${OPSFLOW_IMAGE:-pkgcheck-acme:${VERSION}}" "${dir}/opsflow-docker.sh" || fail "opsflow-docker.sh 的默认镜像应为 pkgcheck-acme:${VERSION}"
no_leftovers "${dir}"
ok "发行版参数"

echo "== 参数校验"
if bash "${PKG}" "${VERSION}" "${ARCH}" --mode compose --image "${APP_IMAGE}" --mysql-image mysql:8.0 --out "${TMP}/bad" >/dev/null 2>&1; then
    fail "MySQL 镜像没有固定小版本时应报错"
fi
if bash "${PKG}" "${VERSION}" "${ARCH}" --mode compose --image "${APP_IMAGE}" --mysql-image mysql:8.0.46 --out "${TMP}/bad" >/dev/null 2>&1; then
    fail "MySQL 镜像不是 8.4 时应报错（compose 的启动参数只适用于 8.4）"
fi
if bash "${PKG}" "${VERSION}" "${ARCH}" --mode compose --name 'bad name' --image "${APP_IMAGE}" --mysql-image "${MYSQL_IMAGE}" --out "${TMP}/bad" >/dev/null 2>&1; then
    fail "--name 含空格时应报错"
fi
ok "参数校验"

echo "全部通过"
