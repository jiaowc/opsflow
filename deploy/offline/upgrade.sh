#!/usr/bin/env bash
# OpsFlow __EDITION__离线升级：在新版本离线包目录里执行
#
# 用法：sudo ./upgrade.sh [--dir /opt/__NAME__] [--force]
#   --force  版本号相同也继续（用于重装同一版本）
#
# 做的事：备份数据库（mysqldump）、.env、data/、{{L:license/、}}docker-compose.yml → 导入新镜像 → 换成新版本启动
# → 等健康检查通过。旧版本镜像保留，失败时用 rollback.sh 回到升级前。
# 跨 MySQL 系列升级（如 8.0 → 8.4）时先打印提示（不阻塞）：MySQL 升级后不能原地退回，
# rollback.sh 只回退程序、MySQL 保持新版本。
set -euo pipefail

# shellcheck source-path=SCRIPTDIR source=lib.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

FORCE=0
parse_dir_arg "$@"
while [ "$#" -gt 0 ]; do
  case "$1" in
    --dir) shift 2 ;;
    --dir=*) shift ;;
    --force) FORCE=1; shift ;;
    -h|--help) sed -n '2,9p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) die "未知参数：$1" ;;
  esac
done

ENV_FILE="$INSTALL_DIR/.env"
[ -f "$ENV_FILE" ] || die "$INSTALL_DIR 下没有 .env，不是 OpsFlow __EDITION__安装目录（首次安装请用 install.sh）"
NEW="$(pkg_value VERSION)"
CUR="$(env_value "$ENV_FILE" OPSFLOW_VERSION)"
[ -n "$CUR" ] || die "读取当前版本失败（.env 里没有 OPSFLOW_VERSION）"
info "当前版本 $CUR，升级到 $NEW，安装目录 $INSTALL_DIR"
if version_lt "$NEW" "$CUR"; then
  die "离线包版本 $NEW 低于当前版本 $CUR，不能降级；要回到旧版本请用 rollback.sh 和升级时的备份"
fi
if [ "$NEW" = "$CUR" ] && [ "$FORCE" -ne 1 ]; then
  die "已经是 $CUR，无需升级（确实要重装同一版本请加 --force）"
fi

check_docker
check_arch
verify_package
check_disk "$INSTALL_DIR" 2048 "安装目录"
mysql_upgrade_notice "$(env_value "$ENV_FILE" MYSQL_IMAGE)" "$(pkg_value MYSQL_IMAGE)"

# ---------- 备份 ----------
TS="$(date +%Y%m%d-%H%M%S)"
BACKUP="$INSTALL_DIR/backup/${TS}-${CUR}"
umask 077
mkdir -p "$BACKUP"
chmod 700 "$INSTALL_DIR/backup" "$BACKUP"
info "备份到 $BACKUP"

wait_db || die "数据库没有就绪，无法备份，升级中止（没有做任何改动）"

# 停应用后再备份，保证数据库和 data/ 是同一时刻；备份失败时把应用重新拉起
abort_backup() {
  compose start "$APP_SERVICE" >/dev/null 2>&1 || true
  die "$1，升级中止（没有做任何改动，应用已重新启动）"
}
info "停止应用（升级期间服务不可用）"
compose stop "$APP_SERVICE" >/dev/null

info "备份数据库（mysqldump）"
if ! dump_db | gzip > "$BACKUP/db.sql.gz"; then
  abort_backup "数据库备份失败"
fi
gzip -t "$BACKUP/db.sql.gz" || abort_backup "数据库备份文件损坏"
gzip -dc "$BACKUP/db.sql.gz" | tail -n 1 | grep -q 'Dump completed' || abort_backup "数据库备份不完整"

info "备份 .env、data/、{{L:license/、}}docker-compose.yml"
# @license-start
files=(.env docker-compose.yml data license)
# @license-else
files=(.env docker-compose.yml data)
# @license-end
[ ! -f "$INSTALL_DIR/VERSION" ] || files+=(VERSION)
tar -C "$INSTALL_DIR" -czf "$BACKUP/files.tar.gz" "${files[@]}" || abort_backup "文件备份失败"
printf 'VERSION=%s\nCREATED=%s\nNEXT_VERSION=%s\n' "$CUR" "$TS" "$NEW" > "$BACKUP/INFO"
info "备份完成：数据库 $(du -h "$BACKUP/db.sql.gz" | awk '{print $1}')，文件 $(du -h "$BACKUP/files.tar.gz" | awk '{print $1}')"

# ---------- 导入新镜像 ----------
load_images

# ---------- 换版本启动 ----------
rollback_hint() {
  cat >&2 <<EOF

升级没有完成。回到升级前（$CUR）的步骤：
  cd $PKG_DIR
  sudo ./rollback.sh --dir $INSTALL_DIR --backup $BACKUP
rollback.sh 会停止应用，恢复备份里的 .env、docker-compose.yml、data/{{L:、license/}}，把数据库恢复到升级前，再用 $CUR 启动。
旧版本镜像 __APP_REPO__:$CUR 仍在本机，不需要旧的离线包。
EOF
}
trap 'rollback_hint' ERR

cp "$PKG_DIR/docker-compose.yml" "$INSTALL_DIR/docker-compose.yml"
cp "$PKG_DIR/INSTALL.md" "$INSTALL_DIR/INSTALL.md"
cp "$PKG_DIR/.env.example" "$INSTALL_DIR/.env.example"
cp "$PKG_DIR/VERSION" "$INSTALL_DIR/VERSION"
copy_docs
chmod 644 "$INSTALL_DIR/docker-compose.yml" "$INSTALL_DIR/INSTALL.md" "$INSTALL_DIR/.env.example" "$INSTALL_DIR/VERSION"
# 新模板里新增的配置项补到 .env（已有的值不动）
while IFS= read -r line; do
  key="${line%%=*}"
  grep -q "^${key}=" "$ENV_FILE" || { env_set "$ENV_FILE" "$key" "${line#*=}"; info "新增配置项 $key"; }
done < <(grep -E '^[A-Z_][A-Z0-9_]*=' "$PKG_DIR/.env.example")
env_set "$ENV_FILE" OPSFLOW_VERSION "$NEW"
env_set "$ENV_FILE" MYSQL_IMAGE "$(pkg_value MYSQL_IMAGE)"

info "用 $NEW 启动"
compose up -d
if ! wait_healthy 420; then
  show_app_logs
  rollback_hint
  exit 1
fi
trap - ERR

cat <<EOF

升级完成：$CUR → $NEW
  备份：$BACKUP（含数据库、.env 和主密钥，请妥善保管；确认新版本运行正常后可按需清理旧备份）
  旧版本镜像 __APP_REPO__:$CUR 仍保留，用于回退；确认不再需要后可执行：docker image rm __APP_REPO__:$CUR
EOF
