#!/usr/bin/env bash
# OpsFlow jar 方式启停脚本
#
# 部署目录里：程序 jar、本脚本、config/application.yml（唯一的配置文件，库地址/账号/密码写在里面）。
# 用法：./opsflow.sh start|stop|restart|status
#
# start 前会检查 config/application.yml 是否存在，以及 data/、logs/ 目录（没有就创建，写不进去就报错）。
#
# 运行时在部署目录下生成：
#   data/          凭据加密主密钥 secret.key、流水线日志等，和数据库一起备份
#   logs/app.log   程序输出；每次启动把上一份改名为 app.log.<时间>.bak，保留最近 5 份
#   opsflow.pid    进程号
#
# 可用环境变量覆盖（也可直接改下面的默认值）：
#   JAVA_HOME      指定 Java 17 或更高版本；不设时用 PATH 里的 java
#   JAVA_OPTS      JVM 参数，默认 -Xms256m -Xmx512m
#   APP_JAR        程序 jar 文件名（放在部署目录下），默认取部署目录下唯一的 opsflow*.jar
#   SERVER_PORT    端口；不设时取 config/application.yml 里的 server.port，再没有就是 8080
#   START_TIMEOUT  等待启动成功的秒数，默认 120
#   STOP_TIMEOUT   等待正常退出的秒数，超时强制结束，默认 30
#   LOG_BACKUP_KEEP 保留的旧日志份数，默认 5
set -euo pipefail

APP_HOME="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "${APP_HOME}"

CONFIG_FILE="${APP_HOME}/config/application.yml"
PID_FILE="${APP_HOME}/opsflow.pid"
LOG_FILE="${APP_HOME}/logs/app.log"
JAVA_OPTS="${JAVA_OPTS:--Xms256m -Xmx512m}"
START_TIMEOUT="${START_TIMEOUT:-120}"
STOP_TIMEOUT="${STOP_TIMEOUT:-30}"
LOG_BACKUP_KEEP="${LOG_BACKUP_KEEP:-5}"
# 内存耗尽时直接退出（带着损坏的状态继续跑更危险），退出前把堆转储写到 logs/；JAVA_OPTS 在后面，同名参数以它为准
OOM_OPTS="-XX:+ExitOnOutOfMemoryError -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=${APP_HOME}/logs"

info()  { echo "[INFO] $*"; }
warn()  { echo "[WARN] $*" >&2; }
fail()  { echo "[ERROR] $*" >&2; exit 1; }

usage() {
    echo "用法: $0 start|stop|restart|status"
    exit 2
}

resolve_jar() {
    if [ -n "${APP_JAR:-}" ]; then
        case "${APP_JAR}" in */*) fail "APP_JAR 只写文件名，jar 要放在部署目录下" ;; esac
        [ -f "${APP_JAR}" ] || fail "找不到程序文件 ${APP_JAR}"
        echo "${APP_JAR}"
        return
    fi
    local jars=()
    local f
    for f in opsflow*.jar; do
        [ -f "${f}" ] && jars+=("${f}")
    done
    [ "${#jars[@]}" -eq 1 ] || fail "部署目录下应有且只有一个 opsflow*.jar（现在 ${#jars[@]} 个），或用 APP_JAR 指定"
    echo "${jars[0]}"
}

resolve_java() {
    local java_bin="java"
    if [ -n "${JAVA_HOME:-}" ]; then
        java_bin="${JAVA_HOME}/bin/java"
    fi
    command -v "${java_bin}" >/dev/null 2>&1 || fail "找不到 java，请安装 Java 17 或更高版本，或设置 JAVA_HOME"
    local version major
    version="$("${java_bin}" -version 2>&1 | awk -F'"' '/version/ {print $2; exit}')"
    major="${version%%.*}"
    if [ "${major}" = "1" ] || ! [ "${major}" -ge 17 ] 2>/dev/null; then
        fail "需要 Java 17 或更高版本，当前是 ${version:-未知}（${java_bin}）"
    fi
    echo "${java_bin}"
}

# 端口：SERVER_PORT 优先，其次 config/application.yml 里 server: 下的 port:，默认 8080
resolve_port() {
    if [ -n "${SERVER_PORT:-}" ]; then
        echo "${SERVER_PORT}"
        return
    fi
    local port
    port="$(awk '
        /^[^[:space:]#]/ { in_server = ($0 ~ /^server:/) }
        in_server && /^  port:/ { gsub(/[^0-9]/, "", $2); print $2; exit }
    ' "${CONFIG_FILE}" 2>/dev/null || true)"
    echo "${port:-8080}"
}

# 读 pid 文件，进程在且确实是本程序时输出 pid
running_pid() {
    [ -f "${PID_FILE}" ] || return 1
    local pid args
    pid="$(tr -dc '0-9' < "${PID_FILE}")"
    [ -n "${pid}" ] || return 1
    args="$(ps -p "${pid}" -o args= 2>/dev/null || true)"
    # pid 可能已被系统复用给别的进程，命令行里要有本目录的 jar 才算
    case "${args}" in
        *"-jar ${APP_HOME}/"*) echo "${pid}"; return 0 ;;
    esac
    return 1
}

health_ok() {
    local port="$1"
    command -v curl >/dev/null 2>&1 || return 2
    curl -fs -o /dev/null --max-time 3 "http://127.0.0.1:${port}/api/health"
}

rotate_log() {
    mkdir -p "$(dirname "${LOG_FILE}")"
    if [ -f "${LOG_FILE}" ]; then
        mv "${LOG_FILE}" "${LOG_FILE}.$(date +%Y%m%d_%H%M%S).bak"
    fi
    local keep="${LOG_BACKUP_KEEP}"
    case "${keep}" in ''|*[!0-9]*) keep=5 ;; esac
    # 文件名里的时间定长，通配符展开的字典序就是时间顺序（旧的在前）
    local backups=("${LOG_FILE}".*.bak)
    [ -e "${backups[0]}" ] || return 0
    local excess=$(( ${#backups[@]} - keep )) i
    for (( i = 0; i < excess; i++ )); do
        rm -f -- "${backups[$i]}"
    done
}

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
    local mode
    mode="$(stat -c '%a' "${CONFIG_FILE}" 2>/dev/null || stat -f '%Lp' "${CONFIG_FILE}" 2>/dev/null || echo '')"
    case "${mode}" in
        ''|600|400) ;;
        *) warn "config/application.yml 里有数据库密码，建议执行 chmod 600 config/application.yml（当前 ${mode}）" ;;
    esac
}

do_start() {
    local pid
    if pid="$(running_pid)"; then
        info "OpsFlow 已在运行（PID ${pid}），不重复启动；要重启请用 $0 restart"
        return 0
    fi
    rm -f "${PID_FILE}"
    check_config
    local jar java_bin port
    jar="$(resolve_jar)"
    java_bin="$(resolve_java)"
    port="$(resolve_port)"
    ensure_dirs data logs
    rotate_log

    info "启动 ${jar}（$("${java_bin}" -version 2>&1 | head -1)）"
    # OOM_OPTS / JAVA_OPTS 需按空格拆成多个参数
    # shellcheck disable=SC2086
    nohup "${java_bin}" ${OOM_OPTS} ${JAVA_OPTS} -jar "${APP_HOME}/${jar}" \
        --spring.config.location="file:${CONFIG_FILE}" >> "${LOG_FILE}" 2>&1 &
    echo $! > "${PID_FILE}"

    local waited=0 rc
    while [ "${waited}" -lt "${START_TIMEOUT}" ]; do
        if ! running_pid >/dev/null; then
            echo "------ logs/app.log 最后 50 行 ------" >&2
            tail -n 50 "${LOG_FILE}" >&2 || true
            rm -f "${PID_FILE}"
            fail "OpsFlow 启动后退出了，见上面的日志"
        fi
        rc=0
        health_ok "${port}" || rc=$?
        if [ "${rc}" -eq 0 ]; then
            info "启动成功（PID $(cat "${PID_FILE}")），访问 http://<本机地址>:${port}"
            info "日志：${LOG_FILE}"
            return 0
        fi
        if [ "${rc}" -eq 2 ]; then
            warn "没有 curl，无法检查是否启动完成；进程已在运行（PID $(cat "${PID_FILE}")），请看日志 ${LOG_FILE}"
            return 0
        fi
        sleep 2
        waited=$(( waited + 2 ))
    done
    echo "------ logs/app.log 最后 50 行 ------" >&2
    tail -n 50 "${LOG_FILE}" >&2 || true
    fail "${START_TIMEOUT} 秒内没有启动完成（健康检查 http://127.0.0.1:${port}/api/health 不通过），进程仍在运行，请看日志"
}

do_stop() {
    local pid
    if ! pid="$(running_pid)"; then
        rm -f "${PID_FILE}"
        info "OpsFlow 没有在运行"
        return 0
    fi
    info "停止 OpsFlow（PID ${pid}）"
    kill "${pid}" 2>/dev/null || true
    local waited=0
    while kill -0 "${pid}" 2>/dev/null; do
        if [ "${waited}" -ge "${STOP_TIMEOUT}" ]; then
            warn "${STOP_TIMEOUT} 秒内没有退出，强制结束"
            kill -9 "${pid}" 2>/dev/null || true
            sleep 1
            break
        fi
        sleep 1
        waited=$(( waited + 1 ))
    done
    rm -f "${PID_FILE}"
    info "已停止"
}

do_status() {
    local pid port rc=0
    port="$(resolve_port)"
    if ! pid="$(running_pid)"; then
        info "OpsFlow 没有在运行"
        return 3
    fi
    health_ok "${port}" || rc=$?
    case "${rc}" in
        0) info "OpsFlow 运行中（PID ${pid}，端口 ${port}），健康检查正常" ;;
        2) info "OpsFlow 运行中（PID ${pid}，端口 ${port}），没有 curl，未做健康检查" ;;
        *) warn "OpsFlow 进程在（PID ${pid}），但健康检查不通过（正在启动，或数据库连不上），请看日志 ${LOG_FILE}"; return 1 ;;
    esac
}

[ $# -eq 1 ] || usage
case "$1" in
    start)   do_start ;;
    stop)    do_stop ;;
    restart) do_stop; do_start ;;
    status)  do_status ;;
    *)       usage ;;
esac
