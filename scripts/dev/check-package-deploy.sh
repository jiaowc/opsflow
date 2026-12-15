#!/usr/bin/env bash
# 检查发布部署包脚本 scripts/release/package-deploy.sh：
#   - 默认（社区版）：生成 jar、docker 单服务、compose 三个包，compose 包不带 License 目录
#   - --license（带 License 的发行版）：compose 包多一个空的 license/，docker-compose.yml 把它只读挂到 /app/license
#   - --no-compose：不生成 compose 包；--license 和 --no-compose 同时给会报错
#   - deploy/docker/opsflow-docker.sh load：从部署目录的 images/ 导入镜像（离线包用），镜像已存在时跳过（需要 Docker）
#   - 本机有 docker compose 时，用 docker compose config 校验生成的 compose 文件能正常解析
# 用假 jar 生成，不需要先编译。CI 的 lint 阶段运行。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
PKG="${ROOT}/scripts/release/package-deploy.sh"
VERSION="$(tr -d '[:space:]' < "${ROOT}/VERSION")"
TMP="$(mktemp -d)"
PKGCHECK_TAG=""
trap 'rm -rf "${TMP}"; [ -z "${PKGCHECK_TAG}" ] || docker image rm "${PKGCHECK_TAG}" >/dev/null 2>&1 || true' EXIT

fail() { echo "失败：$*" >&2; exit 1; }
ok() { echo "  通过：$*"; }

echo "fake" > "${TMP}/fake.jar"

# 解开 compose 包，输出解开后的目录
unpack_compose() {
    local out="$1" prefix="$2"
    local name="${prefix}-compose-${VERSION}"
    [ -f "${out}/${name}.tar.gz" ] || fail "没有生成 ${name}.tar.gz"
    [ -f "${out}/${name}.tar.gz.sha256" ] || fail "没有生成 ${name}.tar.gz.sha256"
    mkdir -p "${out}/x"
    tar -C "${out}/x" -xzf "${out}/${name}.tar.gz"
    echo "${out}/x/${name}"
}

# compose 文件能被 docker compose 正常解析（没有 docker 时跳过）
compose_config() {
    local dir="$1"
    if ! docker compose version >/dev/null 2>&1; then
        echo "  跳过：本机没有 docker compose，不校验 compose 文件解析"
        return 0
    fi
    cp "${dir}/env.example" "${dir}/.env"
    (cd "${dir}" && docker compose config --quiet) || fail "${dir}/docker-compose.yml 不能被 docker compose 解析"
    (cd "${dir}" && docker compose config) > "${dir}/resolved.yml"
    rm -f "${dir}/.env"
}

echo "== 默认参数（社区版）"
out="${TMP}/ce"
bash "${PKG}" --jar "${TMP}/fake.jar" --out "${out}" >/dev/null
for n in "opsflow-${VERSION}" "opsflow-docker-${VERSION}" "opsflow-compose-${VERSION}"; do
    [ -f "${out}/${n}.tar.gz" ] || fail "没有生成 ${n}.tar.gz"
done
dir="$(unpack_compose "${out}" opsflow)"
grep -q 'license' "${dir}/docker-compose.yml" && fail "社区版 compose 不应出现 License 挂载"
[ ! -e "${dir}/license" ] || fail "社区版 compose 包不应带 license/ 目录"
grep -qx "OPSFLOW_IMAGE=ghcr.io/jiaowc/opsflow:${VERSION}" "${dir}/env.example" || fail "社区版 env.example 镜像不对"
compose_config "${dir}"
ok "社区版三个包齐全，compose 不带 License"

echo "== --license（带 License 的发行版）"
out="${TMP}/lic"
bash "${PKG}" --name demo-dist --image example.com/demo --license \
    --jar "${TMP}/fake.jar" --out "${out}" >/dev/null
for n in "demo-dist-${VERSION}" "demo-dist-docker-${VERSION}" "demo-dist-compose-${VERSION}"; do
    [ -f "${out}/${n}.tar.gz" ] || fail "没有生成 ${n}.tar.gz"
done
dir="$(unpack_compose "${out}" demo-dist)"
[ -d "${dir}/license" ] || fail "带 License 的 compose 包缺少 license/ 目录"
[ "$(grep -c -- '- ./license:/app/license:ro' "${dir}/docker-compose.yml")" -eq 1 ] || fail "带 License 的 compose 的 License 挂载应恰好一处"
grep -qF "\${OPSFLOW_IMAGE:-example.com/demo:${VERSION}}" "${dir}/docker-compose.yml" || fail "带 License 的 compose 默认镜像不对"
grep -qx "OPSFLOW_IMAGE=example.com/demo:${VERSION}" "${dir}/env.example" || fail "带 License 的 env.example 镜像不对"
compose_config "${dir}"
if [ -f "${dir}/resolved.yml" ]; then
    # 解析后的挂载必须落在 opsflow 服务上、只读、目标 /app/license
    awk '/^  opsflow:/{f=1} /^  [a-z]/ && !/^  opsflow:/{f=0} f' "${dir}/resolved.yml" > "${dir}/svc.yml"
    grep -q 'target: /app/license' "${dir}/svc.yml" || fail "License 挂载没有落在 opsflow 服务上"
    grep -A3 'target: /app/license' "${dir}/svc.yml" | grep -q 'read_only: true' || fail "License 挂载不是只读"
fi
ok "带 License 的 compose 带 license/ 并只读挂到 opsflow 的 /app/license"

echo "== --no-compose 与参数冲突"
out="${TMP}/nc"
bash "${PKG}" --jar "${TMP}/fake.jar" --out "${out}" --no-compose >/dev/null
[ ! -e "${out}/opsflow-compose-${VERSION}.tar.gz" ] || fail "--no-compose 仍生成了 compose 包"
if bash "${PKG}" --jar "${TMP}/fake.jar" --out "${TMP}/bad" --no-compose --license >/dev/null 2>&1; then
    fail "--license 和 --no-compose 同时给应报错"
fi
ok "--no-compose 不生成 compose 包，和 --license 同时给会报错"

echo "== opsflow-docker.sh load（离线包从 images/ 导入镜像）"
if docker info >/dev/null 2>&1; then
    base="busybox:1.36"
    docker image inspect "${base}" >/dev/null 2>&1 || docker pull -q "${base}" >/dev/null || fail "拉不到测试镜像 ${base}"
    tag="opsflow-pkgcheck:$$-${RANDOM}"
    PKGCHECK_TAG="${tag}"
    app="${TMP}/docker-app"
    mkdir -p "${app}/config" "${app}/images"
    cp "${ROOT}/deploy/docker/opsflow-docker.sh" "${app}/opsflow-docker.sh"
    cp "${ROOT}/config/application.yml" "${app}/config/application.yml"
    docker tag "${base}" "${tag}"
    docker save -o "${app}/images/test.tar" "${tag}"
    docker image rm "${tag}" >/dev/null
    OPSFLOW_IMAGE="${tag}" bash "${app}/opsflow-docker.sh" load > "${TMP}/load1.log" 2>&1 \
        || { cat "${TMP}/load1.log" >&2; fail "load 执行失败"; }
    docker image inspect "${tag}" >/dev/null 2>&1 || fail "load 后本机没有 ${tag}"
    OPSFLOW_IMAGE="${tag}" bash "${app}/opsflow-docker.sh" load > "${TMP}/load2.log" 2>&1 || fail "重复 load 失败"
    grep -q '已存在' "${TMP}/load2.log" || fail "镜像已存在时 load 应跳过导入"
    docker image rm "${tag}" >/dev/null
    rm -rf "${app}/images"
    OPSFLOW_IMAGE="${tag}" bash "${app}/opsflow-docker.sh" load > "${TMP}/load3.log" 2>&1 || fail "没有 images/ 时 load 应正常结束"
    ok "load 从 images/ 导入镜像，已存在时跳过，没有 images/ 时不报错"
else
    echo "  跳过：本机没有可用的 Docker，不检查 load"
fi

echo "部署包检查全部通过"
