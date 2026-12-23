#!/usr/bin/env bash
# OpsFlow __EDITION__离线安装（Docker Compose 单机）
#
# 用法：sudo ./install.sh [--dir /opt/__NAME__] [--port 8080] [--bind 0.0.0.0]{{L: [--license /path/license.lic]}}
#
# 做的事：检查 Docker / Compose / 架构 / 端口 / 磁盘 → 导入镜像 → 在安装目录生成 .env（随机数据库口令和
# 凭据加密主密钥，权限 600）→ 启动 → 等健康检查通过。已安装过的目录不会覆盖，升级请用 upgrade.sh。
set -euo pipefail

# shellcheck source-path=SCRIPTDIR source=lib.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

usage() {
  sed -n '2,7p' "$0" | sed 's/^# \{0,1\}//'
  exit "${1:-0}"
}

PORT=8080
BIND=0.0.0.0
# @license-start
LICENSE_SRC=""
# @license-end
parse_dir_arg "$@"
while [ "$#" -gt 0 ]; do
  case "$1" in
    --dir) shift 2 ;;
    --dir=*) shift ;;
    --port) PORT="${2:?--port 需要参数}"; shift 2 ;;
    --bind) BIND="${2:?--bind 需要参数}"; shift 2 ;;
# @license-start
    --license) LICENSE_SRC="${2:?--license 需要参数}"; shift 2 ;;
# @license-end
    -h|--help) usage 0 ;;
    *) warn "未知参数：$1"; usage 1 ;;
  esac
done

case "$PORT" in
  ''|*[!0-9]*) die "端口必须是数字：$PORT" ;;
esac
# @license-start
[ -z "$LICENSE_SRC" ] || [ -f "$LICENSE_SRC" ] || die "License 文件不存在：$LICENSE_SRC"
# @license-end

VERSION="$(pkg_value VERSION)"
MYSQL_IMAGE="$(pkg_value MYSQL_IMAGE)"
info "OpsFlow __EDITION__ $VERSION（$(pkg_value ARCH)）离线安装，安装目录：$INSTALL_DIR"

# ---------- 检查 ----------
need_cmd awk
need_cmd sed
need_cmd base64
check_docker
check_arch
[ ! -f "$INSTALL_DIR/.env" ] || die "$INSTALL_DIR 已经安装过（存在 .env）。升级请用新版本离线包里的 upgrade.sh；要重装请先按手册卸载"
if [ -n "$(docker ps -aq --filter label=com.docker.compose.project=__NAME__)" ]; then
  die "这台机器上已经有 OpsFlow __EDITION__的容器（可能安装在其他目录）。一台机器只装一套；升级请用 upgrade.sh"
fi
if port_in_use "$PORT"; then
  die "端口 $PORT 已被占用，请用 --port 指定其他端口"
fi
info "端口 $PORT 可用"
mkdir -p "$INSTALL_DIR"
check_disk "$INSTALL_DIR" 2048 "安装目录"
check_disk "$(docker info --format '{{.DockerRootDir}}' 2>/dev/null || echo /var/lib/docker)" 4096 "Docker 数据目录"
mem_mb="$(awk '/MemTotal/ {print int($2/1024)}' /proc/meminfo 2>/dev/null || true)"
if [ -n "$mem_mb" ] && [ "$mem_mb" -lt 3500 ]; then
  warn "内存 ${mem_mb}MB，建议至少 4GB"
fi
verify_package

# ---------- 导入镜像 ----------
load_images

# ---------- 安装目录 ----------
umask 077
# @license-start
mkdir -p "$INSTALL_DIR/data" "$INSTALL_DIR/logs" "$INSTALL_DIR/license" "$INSTALL_DIR/backup"
# @license-else
mkdir -p "$INSTALL_DIR/data" "$INSTALL_DIR/logs" "$INSTALL_DIR/backup"
# @license-end
chmod 700 "$INSTALL_DIR/backup"
# @license-start
chmod 755 "$INSTALL_DIR" "$INSTALL_DIR/license"
# @license-else
chmod 755 "$INSTALL_DIR"
# @license-end
cp "$PKG_DIR/docker-compose.yml" "$INSTALL_DIR/docker-compose.yml"
cp "$PKG_DIR/.env.example" "$INSTALL_DIR/.env.example"
cp "$PKG_DIR/INSTALL.md" "$INSTALL_DIR/INSTALL.md"
cp "$PKG_DIR/VERSION" "$INSTALL_DIR/VERSION"
copy_docs
chmod 644 "$INSTALL_DIR/docker-compose.yml" "$INSTALL_DIR/.env.example" "$INSTALL_DIR/INSTALL.md" "$INSTALL_DIR/VERSION"

rand_pw() { head -c 48 /dev/urandom | base64 | tr -d '/+=\n' | cut -c1-24; }
ENV_FILE="$INSTALL_DIR/.env"
cp "$PKG_DIR/.env.example" "$ENV_FILE"
chmod 600 "$ENV_FILE"
env_set "$ENV_FILE" OPSFLOW_VERSION "$VERSION"
env_set "$ENV_FILE" MYSQL_IMAGE "$MYSQL_IMAGE"
env_set "$ENV_FILE" OPSFLOW_PORT "$PORT"
env_set "$ENV_FILE" OPSFLOW_BIND "$BIND"
env_set "$ENV_FILE" MYSQL_ROOT_PASSWORD "$(rand_pw)"
env_set "$ENV_FILE" MYSQL_PASSWORD "$(rand_pw)"
env_set "$ENV_FILE" OPSFLOW_SECRET_KEY "$(head -c 32 /dev/urandom | base64 | tr -d '\n')"
info "已生成 $ENV_FILE（权限 600，含数据库口令和凭据加密主密钥，请纳入备份）"

# @license-start
if [ -n "$LICENSE_SRC" ]; then
  cp "$LICENSE_SRC" "$INSTALL_DIR/license/license.lic"
  chmod 644 "$INSTALL_DIR/license/license.lic"
  info "已放置 License：$INSTALL_DIR/license/license.lic"
fi

# @license-end
# ---------- 启动 ----------
info "启动服务"
compose up -d
if ! wait_healthy 420; then
  show_app_logs
  die "服务没有在规定时间内通过健康检查。排查后可在 $INSTALL_DIR 下执行 docker compose up -d 重试"
fi

# hostname -I 只有部分发行版支持，取不到时提示用户自行填写
host_hint="$( { hostname -I 2>/dev/null || true; } | awk '{print $1}')"
cat <<EOF

安装完成。
  访问地址：http://${host_hint:-<服务器 IP>}:${PORT}
  初始账号：admin / admin（首次登录会要求修改密码）
  安装目录：$INSTALL_DIR
# @license-start

License：
# @license-end
EOF
# @license-start
if [ -f "$INSTALL_DIR/license/license.lic" ]; then
  echo "  已放置 license/license.lic，启动时已自动导入；可在「系统设置 → License」页面查看。"
else
  echo "  未放置 License，__EDITION__功能暂未开通。任选一种方式导入："
  echo "  1. 把 License 文件放到 $INSTALL_DIR/license/license.lic，然后在安装目录执行 docker compose restart opsflow"
  echo "  2. 登录后在「系统设置 → License」页面粘贴或上传导入"
fi
# @license-end
echo
echo "请备份 $INSTALL_DIR/.env（含凭据加密主密钥），丢失后已保存的凭据无法解密。"
