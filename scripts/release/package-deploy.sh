#!/usr/bin/env bash
# 生成发布附件（GitHub Release 上的部署包），CI 发版和本地验证共用。
#
# 用法：
#   scripts/release/package-deploy.sh --jar <程序 jar> --out <输出目录> [--name <前缀>] [--image <镜像名，不带版本>] [--no-compose] [--license]
#
# 默认生成三个包（版本号取本仓库根目录 VERSION，前缀默认 opsflow）：
#   <前缀>-<版本>.tar.gz          jar 方式：<前缀>.jar、opsflow.sh、config/application.yml
#   <前缀>-docker-<版本>.tar.gz   docker 单服务：opsflow-docker.sh、config/application.yml
#   <前缀>-compose-<版本>.tar.gz  docker-compose 一体：docker-compose.yml、env.example
# --image 指定 docker 单服务和 compose 的默认镜像（默认 ghcr.io/jiaowc/opsflow），版本号自动加上；
# --no-compose 不生成 compose 包（其他发行版有自己的 compose 安装方式时用）。
# --license    compose 包带 License 目录：多一个空的 license/，并把它只读挂到容器的 /app/license（需要导入 License 的发行版用）。
# 每个包旁边生成 <包名>.sha256。
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
# shellcheck source=scripts/release/lib-release.sh
. "${SCRIPT_DIR}/lib-release.sh"

JAR="" OUT="" PREFIX="opsflow" IMAGE="ghcr.io/jiaowc/opsflow" COMPOSE=1 LICENSE=0
die() { echo "错误：$*" >&2; exit 1; }
usage() { sed -n '2,14p' "$0" | sed 's/^# \{0,1\}//'; exit 2; }
while [ "$#" -gt 0 ]; do
    case "$1" in
        --jar) JAR="${2:-}"; shift 2 ;;
        --out) OUT="${2:-}"; shift 2 ;;
        --name) PREFIX="${2:-}"; shift 2 ;;
        --image) IMAGE="${2:-}"; shift 2 ;;
        --no-compose) COMPOSE=0; shift ;;
        --license) LICENSE=1; shift ;;
        -h|--help) usage ;;
        *) die "未知参数：$1" ;;
    esac
done
[ -n "${JAR}" ] && [ -n "${OUT}" ] || usage
[ -f "${JAR}" ] || die "找不到 jar：${JAR}"

VERSION="$(tr -d '[:space:]' < "${ROOT}/VERSION")"
echo "${VERSION}" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$' || die "VERSION 格式应为 x.y.z：${VERSION}"

echo "${PREFIX}" | grep -Eq '^[a-z0-9][a-z0-9-]*$' || die "--name 只能用小写字母、数字和 -：${PREFIX}"
[ -n "${IMAGE}" ] || die "--image 不能为空"
[ "${LICENSE}" -eq 0 ] || [ "${COMPOSE}" -eq 1 ] || die "--license 只作用于 compose 包，不能和 --no-compose 一起用"
JAR_NAME="${PREFIX}.jar"

mkdir -p "${OUT}"
OUT="$(cd "${OUT}" && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf "${WORK}"' EXIT

pack() {
    local name="$1"
    tar -C "${WORK}" -czf "${OUT}/${name}.tar.gz" "${name}"
    (cd "${OUT}" && { sha256sum "${name}.tar.gz" 2>/dev/null || shasum -a 256 "${name}.tar.gz"; } > "${name}.tar.gz.sha256")
    echo "  ${OUT}/${name}.tar.gz"
}

echo "生成部署包（版本 ${VERSION}）："

# 1. jar 方式
dir="${PREFIX}-${VERSION}"
mkdir -p "${WORK}/${dir}/config"
cp "${JAR}" "${WORK}/${dir}/${JAR_NAME}"
cp "${ROOT}/config/application.yml" "${WORK}/${dir}/config/application.yml"
cp "${ROOT}/deploy/jar/opsflow.sh" "${WORK}/${dir}/opsflow.sh"
chmod 0755 "${WORK}/${dir}/opsflow.sh"
chmod 0600 "${WORK}/${dir}/config/application.yml"
pack "${dir}"

# 2. docker 单服务
dir="${PREFIX}-docker-${VERSION}"
mkdir -p "${WORK}/${dir}/config"
cp "${ROOT}/config/application.yml" "${WORK}/${dir}/config/application.yml"
cp "${ROOT}/deploy/docker/opsflow-docker.sh" "${WORK}/${dir}/opsflow-docker.sh"
set_default_image "${WORK}/${dir}/opsflow-docker.sh" "${IMAGE}" "${VERSION}"
chmod 0755 "${WORK}/${dir}/opsflow-docker.sh"
chmod 0600 "${WORK}/${dir}/config/application.yml"
pack "${dir}"

# 3. docker-compose 一体
if [ "${COMPOSE}" -eq 1 ]; then
    dir="${PREFIX}-compose-${VERSION}"
    mkdir -p "${WORK}/${dir}"
    cp "${ROOT}/deploy/compose/docker-compose.yml" "${WORK}/${dir}/docker-compose.yml"
    cp "${ROOT}/deploy/compose/env.example" "${WORK}/${dir}/env.example"
    set_default_image "${WORK}/${dir}/docker-compose.yml" "${IMAGE}" "${VERSION}"
    IMG="${IMAGE}:${VERSION}" perl -pi -e 's#^OPSFLOW_IMAGE=.*#OPSFLOW_IMAGE=$ENV{IMG}#' "${WORK}/${dir}/env.example"
    grep -qx "OPSFLOW_IMAGE=${IMAGE}:${VERSION}" "${WORK}/${dir}/env.example" || die "env.example 的镜像没有替换成功"
    if [ "${LICENSE}" -eq 1 ]; then
        # 在 ./logs 挂载后面加 License 目录（只读挂目录而不是单个文件：换文件后重启即可生效）
        perl -0pi -e 's#^(\s*)- \./logs:/app/logs\n#$&$1\# License：把 license.lic 放进 ./license/ 后执行 docker compose restart opsflow 自动导入；也可以登录后在页面导入\n$1- ./license:/app/license:ro\n#m' "${WORK}/${dir}/docker-compose.yml"
        grep -qF -- '- ./license:/app/license:ro' "${WORK}/${dir}/docker-compose.yml" || die "docker-compose.yml 没有加上 License 目录挂载"
        mkdir -p "${WORK}/${dir}/license"
    fi
    pack "${dir}"
fi
