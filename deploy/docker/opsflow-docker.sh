#!/usr/bin/env bash
# OpsFlow docker 单服务启停脚本：只跑程序容器，连接已有的 MySQL（自建或云数据库）
#
# 部署目录里：本脚本、config/application.yml（库地址/账号/密码写在里面，和 jar 方式是同一份配置）。
# 用法：./opsflow-docker.sh install|load|start|stop|restart|status|logs
#   install  首次部署：先导入镜像（同 load），再启动（同 start）
#   load     从部署目录的 images/*.tar 导入镜像（离线安装包自带；本机已有该镜像时跳过，没有 images/ 时什么都不做）
#
# start 前会检查 config/application.yml 是否存在，以及 data/、logs/ 目录（没有就创建，写不进去就报错）。
#
# 注意：容器里的 127.0.0.1 是容器自己。数据库在本机时，config/application.yml 里写宿主机的内网 IP，
# 或写 host.docker.internal（脚本已加 --add-host host.docker.internal:host-gateway）。
#
# 部署目录下有 license/ 目录时，只读挂到容器的 /app/license（需要 License 的发行版把 license.lic 放进去，restart 后自动导入）。
#
# 运行时在部署目录下生成 data/（凭据加密主密钥 secret.key、流水线日志等，和数据库一起备份）和 logs/。
#
# 可用环境变量覆盖（也可直接改下面的默认值）：
#   OPSFLOW_IMAGE      镜像，默认见下一行；升级时改版本号后执行 restart
#   OPSFLOW_CONTAINER  容器名，默认 opsflow
#   OPSFLOW_PORT       宿主机端口，默认 8080
#   JAVA_OPTS          JVM 参数，默认 -Xms256m -Xmx512m
#   START_TIMEOUT      等待启动成功的秒数，默认 120
set -euo pipefail

OPSFLOW_IMAGE="${OPSFLOW_IMAGE:-ghcr.io/jiaowc/opsflow:1.3.0}"
OPSFLOW_CONTAINER="${OPSFLOW_CONTAINER:-opsflow}"
OPSFLOW_PORT="${OPSFLOW_PORT:-8080}"
JAVA_OPTS="${JAVA_OPTS:--Xms256m -Xmx512m}"
START_TIMEOUT="${START_TIMEOUT:-120}"

APP_HOME="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CONFIG_FILE="${APP_HOME}/config/application.yml"

info()  { echo "[INFO] $*"; }
warn()  { echo "[WARN] $*" >&2; }
fail()  { echo "[ERROR] $*" >&2; exit 1; }

usage() {
    echo "用法: $0 install|load|start|stop|restart|status|logs"
    exit 2
}

command -v docker >/dev/null 2>&1 || fail "找不到 docker 命令"

container_exists()  { docker container inspect "${OPSFLOW_CONTAINER}" >/dev/null 2>&1; }
container_running() { [ "$(docker container inspect -f '{{.State.Running}}' "${OPSFLOW_CONTAINER}" 2>/dev/null)" = "true" ]; }
container_health()  { docker container inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' "${OPSFLOW_CONTAINER}" 2>/dev/null; }

# 启动前检查部署目录下需要的目录：data/（主密钥、流水线日志）、logs/（日志）
# 不存在就创建；存在但不是目录或当前用户写不进去时报错退出，不带着问题启动
ensure_dirs() {
    local dir
    for dir in "$@"; do
        if [ -e "${APP_HOME}/${dir}" ] && [ ! -d "${APP_HOME}/${dir}" ]; then
            fail "${APP_HOME}/${dir} 已存在但不是目录"
        fi
        if [ ! -d "${APP_HOME}/${dir}" ]; then
            mkdir -p "${APP_HOME}/${dir}" || fail "无法创建目录 ${APP_HOME}/${dir}"
            info "创建目录 ${dir}/"
        fi
        [ -w "${APP_HOME}/${dir}" ] || fail "当前用户 $(id -un) 没有 ${APP_HOME}/${dir} 的写权限，请改属主（chown）后再启动"
    done
}

check_config() {
    [ -f "${CONFIG_FILE}" ] || fail "缺少配置文件 ${CONFIG_FILE}（部署包里自带，放在部署目录的 config/ 下）"
    if grep -Eq 'jdbc:mysql://(127\.0\.0\.1|localhost)[:/]' "${CONFIG_FILE}"; then
        warn "config/application.yml 里的数据库地址是 127.0.0.1/localhost，在容器里指容器自己；库在本机时请改成宿主机内网 IP 或 host.docker.internal"
    fi
}

# 离线安装包：把 images/ 里 docker save 导出的镜像导入本机
do_load() {
    local tar count=0
    if [ ! -d "${APP_HOME}/images" ]; then
        info "部署目录下没有 images/，不需要导入镜像"
        return 0
    fi
    if docker image inspect "${OPSFLOW_IMAGE}" >/dev/null 2>&1; then
        info "镜像 ${OPSFLOW_IMAGE} 已存在，跳过导入"
        return 0
    fi
    for tar in "${APP_HOME}"/images/*.tar; do
        [ -f "${tar}" ] || continue
        info "导入镜像 images/$(basename "${tar}")"
        docker load -i "${tar}" >/dev/null || fail "导入镜像失败：${tar}"
        count=$(( count + 1 ))
    done
    [ "${count}" -gt 0 ] || fail "images/ 里没有 .tar 镜像文件"
    docker image inspect "${OPSFLOW_IMAGE}" >/dev/null 2>&1 \
        || fail "导入后仍找不到镜像 ${OPSFLOW_IMAGE}，请确认脚本和安装包是同一个版本"
    info "镜像导入完成"
}

do_start() {
    if container_running; then
        info "容器 ${OPSFLOW_CONTAINER} 已在运行，不重复启动；要重启请用 $0 restart"
        return 0
    fi
    check_config
    if container_exists; then
        # 已停止的旧容器：按当前镜像和参数重建，镜像升级也走这一步
        docker rm "${OPSFLOW_CONTAINER}" >/dev/null
    fi
    ensure_dirs data logs
    local license_mount=()
    if [ -d "${APP_HOME}/license" ]; then
        license_mount=(-v "${APP_HOME}/license:/app/license:ro")
    fi
    info "启动容器 ${OPSFLOW_CONTAINER}（镜像 ${OPSFLOW_IMAGE}，端口 ${OPSFLOW_PORT}）"
    docker run -d --name "${OPSFLOW_CONTAINER}" --restart unless-stopped \
        --add-host host.docker.internal:host-gateway \
        -p "${OPSFLOW_PORT}:8080" \
        -e TZ=Asia/Shanghai \
        -e JAVA_OPTS="${JAVA_OPTS}" \
        -v "${CONFIG_FILE}:/app/config/application.yml:ro" \
        -v "${APP_HOME}/data:/app/data" \
        -v "${APP_HOME}/logs:/app/logs" \
        "${license_mount[@]+"${license_mount[@]}"}" \
        "${OPSFLOW_IMAGE}" >/dev/null

    local waited=0 status
    while [ "${waited}" -lt "${START_TIMEOUT}" ]; do
        if ! container_running; then
            docker logs --tail 50 "${OPSFLOW_CONTAINER}" >&2 || true
            fail "容器启动后退出了，见上面的日志"
        fi
        status="$(container_health)"
        if [ "${status}" = "healthy" ]; then
            info "启动成功，访问 http://<本机地址>:${OPSFLOW_PORT}"
            info "查看日志：$0 logs"
            return 0
        fi
        sleep 3
        waited=$(( waited + 3 ))
    done
    docker logs --tail 50 "${OPSFLOW_CONTAINER}" >&2 || true
    fail "${START_TIMEOUT} 秒内没有启动完成（健康检查未通过），容器仍在运行，请用 $0 logs 查看"
}

do_stop() {
    if ! container_exists; then
        info "容器 ${OPSFLOW_CONTAINER} 不存在，没有在运行"
        return 0
    fi
    info "停止并删除容器 ${OPSFLOW_CONTAINER}（data/ 和 logs/ 保留在部署目录）"
    docker stop -t 30 "${OPSFLOW_CONTAINER}" >/dev/null || true
    docker rm "${OPSFLOW_CONTAINER}" >/dev/null
    info "已停止"
}

do_status() {
    if ! container_running; then
        info "容器 ${OPSFLOW_CONTAINER} 没有在运行"
        return 3
    fi
    local status image
    status="$(container_health)"
    image="$(docker container inspect -f '{{.Config.Image}}' "${OPSFLOW_CONTAINER}")"
    case "${status}" in
        healthy) info "运行中（镜像 ${image}，端口 ${OPSFLOW_PORT}），健康检查正常" ;;
        *) warn "容器在运行（镜像 ${image}），健康状态：${status}（正在启动，或数据库连不上），请用 $0 logs 查看"; return 1 ;;
    esac
}

[ $# -eq 1 ] || usage
case "$1" in
    install) do_load; do_start ;;
    load)    do_load ;;
    start)   do_start ;;
    stop)    do_stop ;;
    restart) do_stop; do_start ;;
    status)  do_status ;;
    logs)    docker logs --tail 200 -f "${OPSFLOW_CONTAINER}" ;;
    *)       usage ;;
esac
