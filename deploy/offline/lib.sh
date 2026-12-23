#!/usr/bin/env bash
# OpsFlow __EDITION__离线包：install.sh / upgrade.sh / rollback.sh 共用的函数。
# 由这些脚本 source，不单独执行。

PKG_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEFAULT_DIR="/opt/__NAME__"
APP_SERVICE="opsflow"
DB_SERVICE="mysql"

info()  { printf '[%s] %s\n' "$(date '+%H:%M:%S')" "$*"; }
warn()  { printf '[%s] 警告：%s\n' "$(date '+%H:%M:%S')" "$*" >&2; }
die()   { printf '[%s] 错误：%s\n' "$(date '+%H:%M:%S')" "$*" >&2; exit 1; }

# 读取包信息（VERSION 文件，KEY=VALUE）
pkg_value() {
  sed -n "s/^$1=//p" "$PKG_DIR/VERSION" | head -n 1
}

# 读取安装目录 .env 里的某个值（不输出其他行）
env_value() {
  local file="$1" key="$2"
  [ -f "$file" ] || return 0
  sed -n "s/^${key}=//p" "$file" | tail -n 1
}

# 修改或追加 .env 里的某个值；保持文件权限 600
env_set() {
  local file="$1" key="$2" value="$3" tmp
  tmp="$(mktemp "${file}.XXXXXX")"
  chmod 600 "$tmp"
  if grep -q "^${key}=" "$file"; then
    awk -v k="$key" -v v="$value" 'BEGIN{FS=OFS="="} $1==k {print k "=" v; next} {print}' "$file" > "$tmp"
  else
    cat "$file" > "$tmp"
    printf '%s=%s\n' "$key" "$value" >> "$tmp"
  fi
  mv "$tmp" "$file"
}

# 版本比较：a < b 返回 0
version_lt() {
  [ "$1" != "$2" ] && [ "$(printf '%s\n%s\n' "$1" "$2" | sort -V | head -n 1)" = "$1" ]
}

# MySQL 镜像的系列（标签的前两段，如 mysql:8.4.13 → 8.4）；没有标签或标签不是版本号时输出空
mysql_series() {
  local tag="${1##*:}"
  [ "$tag" != "$1" ] || return 0
  printf '%s\n' "$tag" | sed -n 's/^\([0-9][0-9]*\.[0-9][0-9]*\)\..*$/\1/p'
}

# 升级跨 MySQL 系列（如 8.0 → 8.4）时打印提示，不阻塞：mysql_upgrade_notice <原来的镜像> <新镜像>
mysql_upgrade_notice() {
  local from to
  from="$(mysql_series "$1")"
  to="$(mysql_series "$2")"
  [ -n "$from" ] && [ -n "$to" ] && version_lt "$from" "$to" || return 0
  cat >&2 <<EOF

==================================================================================
 注意：这次升级会把 MySQL 从 $from（$1）升到 $to（$2）。
 - 新版 MySQL 第一次启动时自动升级数据卷，之后不能再用 $from 打开；
 - 下面会先用 mysqldump 备份数据库。回退（rollback.sh）只回退程序，MySQL 保持 $to，
   数据从这次的备份导入；
 - 确实要把 MySQL 也退回 $from，见安装手册 INSTALL.md「把 MySQL 退回 $from」。
==================================================================================

EOF
}

# 回退时 MySQL 不跟着降：数据卷被新系列的 MySQL 升级过，旧系列打不开（如 8.4 → 8.0 会拒绝启动）。
# 备份里恢复出来的 .env 的 MYSQL_IMAGE 系列比当前低时，改回当前镜像，并把恢复出来的 docker-compose.yml 里
# 8.4 已删除的 --default-authentication-plugin 换成 --mysql-native-password=ON（老账号照常登录）。
# keep_mysql_on_rollback <.env> <docker-compose.yml> <当前 MySQL 镜像>；做了调整返回 0，不用调整返回 1
keep_mysql_on_rollback() {
  local env_file="$1" compose_file="$2" cur_image="$3" old_image old cur tmp
  old_image="$(env_value "$env_file" MYSQL_IMAGE)"
  old="$(mysql_series "$old_image")"
  cur="$(mysql_series "$cur_image")"
  [ -n "$old" ] && [ -n "$cur" ] && version_lt "$old" "$cur" || return 1
  env_set "$env_file" MYSQL_IMAGE "$cur_image"
  tmp="$(mktemp "${compose_file}.XXXXXX")"
  sed 's/--default-authentication-plugin=[A-Za-z_]*/--mysql-native-password=ON/' "$compose_file" > "$tmp"
  # 写回原文件（保留原来的权限和属主）
  cat "$tmp" > "$compose_file"
  rm -f "$tmp"
  info "MySQL 保持 $cur_image：数据卷已被 $cur 升级过，$old_image 打不开；只回退程序"
}

need_cmd() {
  command -v "$1" >/dev/null 2>&1 || die "缺少命令 $1，请先安装"
}

check_docker() {
  need_cmd docker
  docker info >/dev/null 2>&1 || die "无法连接 Docker：请确认 Docker 已启动，并用 root 或 docker 组用户执行"
  local server compose
  server="$(docker version --format '{{.Server.Version}}' 2>/dev/null || true)"
  [ -n "$server" ] || die "读取 Docker 版本失败"
  if version_lt "$server" "20.10.0"; then
    die "Docker 版本 $server 过低，需要 20.10 及以上"
  fi
  docker compose version >/dev/null 2>&1 || die "缺少 Docker Compose v2（docker compose 命令），请安装 docker-compose-plugin"
  compose="$(docker compose version --short 2>/dev/null | sed 's/^v//')"
  if [ -n "$compose" ] && version_lt "$compose" "2.0.0"; then
    die "Docker Compose 版本 $compose 过低，需要 2.0 及以上"
  fi
  info "Docker $server，Docker Compose ${compose:-未知}"
}

# 包里的镜像架构必须和 Docker 主机一致
check_arch() {
  local want host
  want="$(pkg_value ARCH)"
  host="$(docker info --format '{{.Architecture}}' 2>/dev/null || true)"
  case "$host" in
    x86_64|amd64) host=amd64 ;;
    aarch64|arm64) host=arm64 ;;
  esac
  [ "$host" = "$want" ] && return 0
  # 仅供测试：在另一种架构上靠 CPU 仿真验证安装流程（性能很差，不能用于正式环境）
  if [ "${OPSFLOW_ALLOW_ARCH_MISMATCH:-}" = "1" ]; then
    warn "本包是 $want 版，Docker 是 ${host:-未知} 架构，已按 OPSFLOW_ALLOW_ARCH_MISMATCH=1 继续（只用于测试）"
    return 0
  fi
  die "本包是 $want 版，这台机器的 Docker 是 ${host:-未知} 架构，请换用对应架构的离线包"
}

# 校验包内文件完整性
verify_package() {
  [ -f "$PKG_DIR/SHA256SUMS" ] || die "缺少 SHA256SUMS，离线包不完整"
  info "校验离线包文件"
  local out
  # 不用 --quiet：busybox（Alpine 等）的 sha256sum 不支持。输出先收下来，成功时不刷屏，失败时只打印不是 OK 的行
  if command -v sha256sum >/dev/null 2>&1; then
    out="$(cd "$PKG_DIR" && sha256sum -c SHA256SUMS 2>&1)" || checksum_failed "$out"
  elif command -v shasum >/dev/null 2>&1; then
    out="$(cd "$PKG_DIR" && shasum -a 256 -c SHA256SUMS 2>&1)" || checksum_failed "$out"
  else
    warn "没有 sha256sum / shasum，跳过文件校验"
  fi
}

# 把包里的使用文档放到安装目录，整个目录换成本版本的
copy_docs() {
  [ -d "$PKG_DIR/docs" ] || return 0
  rm -rf "$INSTALL_DIR/docs"
  cp -R "$PKG_DIR/docs" "$INSTALL_DIR/docs"
  chmod 755 "$INSTALL_DIR/docs"
  chmod 644 "$INSTALL_DIR"/docs/*
}

checksum_failed() {
  printf '%s\n' "$1" | grep -v ': OK$' >&2 || true
  die "文件校验失败，离线包可能损坏，请重新下载"
}

# 端口是否已被占用：占用返回 0
port_in_use() {
  local port="$1"
  if command -v ss >/dev/null 2>&1; then
    ss -ltnH 2>/dev/null | awk '{print $4}' | grep -Eq "[:.]${port}$"
  elif command -v netstat >/dev/null 2>&1; then
    netstat -ltn 2>/dev/null | awk '{print $4}' | grep -Eq "[:.]${port}$"
  else
    (exec 3<>"/dev/tcp/127.0.0.1/${port}") 2>/dev/null
  fi
}

# 剩余空间（MB）
free_mb() {
  df -Pm "$1" 2>/dev/null | awk 'NR==2 {print $4}'
}

check_disk() {
  local path="$1" need_mb="$2" label="$3" avail
  avail="$(free_mb "$path")"
  if [ -z "$avail" ]; then
    warn "无法读取 $label（$path）的剩余空间，跳过检查"
    return 0
  fi
  [ "$avail" -ge "$need_mb" ] || die "$label（$path）剩余 ${avail}MB，至少需要 ${need_mb}MB"
  info "$label（$path）剩余 ${avail}MB"
}

# 加载包里的镜像，并确认架构
load_images() {
  local tar ref arch want
  want="$(pkg_value ARCH)"
  for tar in "$PKG_DIR"/images/*.tar; do
    info "导入镜像 $(basename "$tar")（可能需要一两分钟）"
    docker load -i "$tar" >/dev/null || die "导入镜像失败：$tar"
  done
  for ref in "$(pkg_value APP_IMAGE)" "$(pkg_value MYSQL_IMAGE)"; do
    arch="$(docker image inspect "$ref" --format '{{.Architecture}}' 2>/dev/null || true)"
    [ "$arch" = "$want" ] || die "镜像 $ref 导入后架构为 ${arch:-缺失}，应为 $want"
    info "镜像就绪：$ref（$arch）"
  done
}

compose() {
  docker compose --project-directory "$INSTALL_DIR" -f "$INSTALL_DIR/docker-compose.yml" --env-file "$INSTALL_DIR/.env" "$@"
}

# 在 MySQL 容器里执行命令；root 口令取容器自己的环境变量，不出现在宿主机命令行和进程列表里
db_exec() {
  compose exec -T "$DB_SERVICE" sh -c "MYSQL_PWD=\"\$MYSQL_ROOT_PASSWORD\" exec $1"
}

# 把整个 opsflow 库导出到标准输出（带建库语句，可直接用 mysql 导回）
dump_db() {
  db_exec 'mysqldump -uroot --single-transaction --routines --triggers --hex-blob --databases opsflow'
}

# 启动数据库并等它可用；超时返回 1
wait_db() {
  local waited=0
  compose up -d "$DB_SERVICE" >/dev/null
  until db_exec 'mysqladmin ping -h 127.0.0.1 -uroot --silent' >/dev/null 2>&1; do
    [ "$waited" -lt 120 ] || return 1
    sleep 3
    waited=$((waited + 3))
  done
}

app_container() {
  compose ps -q "$APP_SERVICE" 2>/dev/null | head -n 1
}

# 等待__EDITION__容器健康检查通过；超时返回 1
wait_healthy() {
  local timeout="${1:-300}" waited=0 cid status
  info "等待服务启动（最长 ${timeout} 秒）"
  while [ "$waited" -lt "$timeout" ]; do
    cid="$(app_container)"
    if [ -n "$cid" ]; then
      status="$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$cid" 2>/dev/null || true)"
      case "$status" in
        healthy)
          info "健康检查通过：$(docker exec "$cid" curl -fsS http://127.0.0.1:8080/api/health 2>/dev/null || echo '(读取 /api/health 失败)')"
          return 0 ;;
        exited|dead)
          warn "__EDITION__容器已退出"
          return 1 ;;
      esac
    fi
    sleep 5
    waited=$((waited + 5))
  done
  return 1
}

show_app_logs() {
  warn "最近的应用日志："
  compose logs --tail 60 "$APP_SERVICE" >&2 || true
}

# 选择安装目录：--dir 参数优先
parse_dir_arg() {
  INSTALL_DIR="$DEFAULT_DIR"
  while [ "$#" -gt 0 ]; do
    case "$1" in
      --dir) INSTALL_DIR="${2:?--dir 需要参数}"; shift 2 ;;
      --dir=*) INSTALL_DIR="${1#--dir=}"; shift ;;
      *) shift ;;
    esac
  done
  INSTALL_DIR="${INSTALL_DIR%/}"
}
