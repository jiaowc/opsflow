#!/usr/bin/env bash
# OpsFlow __EDITION__回退：回到某次升级前的版本和数据
#
# 用法：sudo ./rollback.sh [--dir /opt/__NAME__] [--backup <备份目录>] [--yes]
#   --backup  upgrade.sh 生成的备份目录（<安装目录>/backup/<时间>-<版本>），不填用最新的一份
#   --yes     不再询问确认
#
# 会停止应用，恢复备份里的 .env、docker-compose.yml、data/{{L:、license/}}，把数据库恢复到备份时刻，
# 再用备份时的版本启动。备份之后产生的数据会丢失；恢复前会把当前数据库另存一份。
# 升级时 MySQL 换了系列（如 8.0 → 8.4）的，MySQL 保持当前版本（升级过的数据卷旧版本打不开），只回退程序；
# 要用新版本离线包里的 rollback.sh 执行（升级失败时的提示就是这样写的）。
set -euo pipefail

# shellcheck source-path=SCRIPTDIR source=lib.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

BACKUP=""
YES=0
parse_dir_arg "$@"
while [ "$#" -gt 0 ]; do
  case "$1" in
    --dir) shift 2 ;;
    --dir=*) shift ;;
    --backup) BACKUP="${2:?--backup 需要参数}"; shift 2 ;;
    --yes|-y) YES=1; shift ;;
    -h|--help) sed -n '2,10p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) die "未知参数：$1" ;;
  esac
done

[ -f "$INSTALL_DIR/.env" ] || die "$INSTALL_DIR 不是 OpsFlow __EDITION__安装目录"
if [ -z "$BACKUP" ]; then
  BACKUP="$(find "$INSTALL_DIR/backup" -mindepth 2 -maxdepth 2 -name INFO -print 2>/dev/null | sort | tail -n 1 | xargs -r dirname)"
  [ -n "$BACKUP" ] || die "$INSTALL_DIR/backup 下没有升级备份"
fi
BACKUP="${BACKUP%/}"
for f in INFO db.sql.gz files.tar.gz; do
  [ -f "$BACKUP/$f" ] || die "备份不完整，缺少 $BACKUP/$f"
done
OLD="$(sed -n 's/^VERSION=//p' "$BACKUP/INFO")"
CUR="$(env_value "$INSTALL_DIR/.env" OPSFLOW_VERSION)"
check_docker
docker image inspect "__APP_REPO__:$OLD" >/dev/null 2>&1 \
  || die "本机没有 __APP_REPO__:$OLD 镜像。请先在 $OLD 版离线包目录执行：docker load -i images/__APP_FILE__-$OLD.tar"
gzip -t "$BACKUP/db.sql.gz" || die "备份的数据库文件损坏：$BACKUP/db.sql.gz"

cat <<EOF
即将回退：
  当前版本：${CUR:-未知}  →  回到：$OLD
  使用备份：$BACKUP
  数据库会恢复到备份时刻，备份之后新增或修改的数据会丢失（恢复前当前数据库另存到备份目录）。
EOF
CUR_MYSQL="$(env_value "$INSTALL_DIR/.env" MYSQL_IMAGE)"
OLD_MYSQL="$(tar -xzOf "$BACKUP/files.tar.gz" .env 2>/dev/null | sed -n 's/^MYSQL_IMAGE=//p' | tail -n 1 || true)"
if [ -n "$OLD_MYSQL" ] && [ -n "$(mysql_series "$CUR_MYSQL")" ] && version_lt "$(mysql_series "$OLD_MYSQL")" "$(mysql_series "$CUR_MYSQL")"; then
  echo "  MySQL 保持 $CUR_MYSQL，不退回 $OLD_MYSQL（升级过的数据卷旧版本打不开），数据从备份导入。"
fi
if [ "$YES" -ne 1 ]; then
  printf '确认回退请输入 yes：'
  read -r answer
  [ "$answer" = "yes" ] || die "已取消，没有做任何改动"
fi

TS="$(date +%Y%m%d-%H%M%S)"
umask 077

info "停止应用"
compose stop "$APP_SERVICE" >/dev/null 2>&1 || true

info "另存当前数据库到 $BACKUP/before-rollback-$TS.sql.gz"
wait_db || die "数据库没有就绪，回退中止（应用已停止，可执行 docker compose start opsflow 恢复）"
dump_db | gzip > "$BACKUP/before-rollback-$TS.sql.gz" || die "另存当前数据库失败，回退中止（应用已停止，可执行 docker compose start opsflow 恢复）"

info "恢复 .env、docker-compose.yml、data/{{L:、license/}}"
tar -C "$INSTALL_DIR" -xzf "$BACKUP/files.tar.gz"
keep_mysql_on_rollback "$INSTALL_DIR/.env" "$INSTALL_DIR/docker-compose.yml" "$CUR_MYSQL" || true

info "恢复数据库"
db_exec 'mysql -uroot -e "DROP DATABASE IF EXISTS opsflow"'
gzip -dc "$BACKUP/db.sql.gz" | db_exec 'mysql -uroot'

info "用 $OLD 启动"
compose up -d
if ! wait_healthy 420; then
  show_app_logs
  die "回退后服务没有通过健康检查，{{L:请把上面的日志发给技术支持||请根据上面的日志排查}}"
fi
cat <<EOF

已回退到 $OLD。
  恢复前的数据库另存在：$BACKUP/before-rollback-$TS.sql.gz
EOF
