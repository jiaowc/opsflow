#!/usr/bin/env bash
# 检查各处自带的 MySQL 是否一致、能在当前 MySQL 系列上启动（CI 的 lint 步骤会跑；只读，不改文件，不需要 Docker）。
#
# 用法：
#   scripts/dev/check-mysql.sh [仓库根目录]
#   根目录默认为本脚本所在仓库；私有仓库里调用 submodule 的这份：community/scripts/dev/check-mysql.sh .
#
# 基准：离线包脚本 scripts/release/package-offline.sh 的 DEFAULT_MYSQL_IMAGE（私有仓库取 community/ 里的），
# 必须固定到 MYSQL_SERIES 系列的小版本。检查：
#   1. compose 文件（*docker-compose*.yml）、Dockerfile* 里的 MySQL 镜像 = 基准；Helm values 的 mysql.image.tag = 基准的标签
#   2. compose 文件、Dockerfile*、*.cnf、Helm chart 里没有 --default-authentication-plugin（8.4 已删除，带着它 mysqld 起不来）
#   3. 带 MySQL 服务的 compose 文件都打开 --mysql-native-password=ON（8.0 建的老数据卷里账号是 mysql_native_password，
#      8.4 默认不加载这个插件，不打开就登录不了）
#   4. 脚本里不再用 IDENTIFIED WITH mysql_native_password 建或改账号
#   5. 体验镜像的 mysql.cnf 显式设置 innodb_log_buffer_size（8.4 默认 64M，体验镜像压回 16M）
# 不检查：文档（docs/、*.md）、升级说明；离线包的 compose 镜像来自 .env 的 MYSQL_IMAGE，由打包脚本写入。
set -euo pipefail

# 支持的 MySQL 系列；换 LTS 系列时改这里和基准镜像
MYSQL_SERIES="8.4"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "${1:-$SCRIPT_DIR/../..}" && pwd)"
cd "$ROOT"

git rev-parse --is-inside-work-tree >/dev/null 2>&1 || { echo "不是 git 仓库：$ROOT" >&2; exit 2; }

if [ -d ee/repo ]; then
  LAYOUT="开发分支"
elif [ -f .gitmodules ] && [ -d community ]; then
  LAYOUT="私有仓库"
else
  LAYOUT="公开仓库"
fi

fail=0
err() { echo "  ✗ $*"; fail=1; }

# 基准镜像
pkg=scripts/release/package-offline.sh
[ "$LAYOUT" = "私有仓库" ] && pkg="community/$pkg"
[ -f "$pkg" ] || { echo "找不到 $pkg（私有仓库要先初始化 submodule）" >&2; exit 2; }
EXPECTED="$(sed -n 's/^DEFAULT_MYSQL_IMAGE="\([^"]*\)"$/\1/p' "$pkg")"
[ -n "$EXPECTED" ] || { echo "$pkg 里没有 DEFAULT_MYSQL_IMAGE=\"...\"" >&2; exit 2; }
TAG="${EXPECTED##*:}"
echo "检查 MySQL（$LAYOUT，基准 $EXPECTED）"
case "$TAG" in
  "$MYSQL_SERIES".[0-9]*) ;;
  *) err "$pkg 的 DEFAULT_MYSQL_IMAGE 应固定到 $MYSQL_SERIES 的小版本（如 mysql:$MYSQL_SERIES.x），现在是 $EXPECTED" ;;
esac

compose_files=()
docker_files=()
while IFS= read -r f; do compose_files+=("$f"); done < <(git ls-files -- '*docker-compose*.yml' '*docker-compose*.yaml')
while IFS= read -r f; do docker_files+=("$f"); done < <(git ls-files -- '*Dockerfile*')

# 1. 镜像版本
for f in "${compose_files[@]}"; do
  while IFS= read -r hit; do
    ref="$(echo "${hit#*:}" | sed -E 's/^[[:space:]]*image:[[:space:]]*//; s/[[:space:]#].*$//; s/^"//; s/"$//')"
    [ "$ref" = "$EXPECTED" ] || err "$f:${hit%%:*} 的 MySQL 镜像是 $ref，应为 $EXPECTED"
  done < <(grep -nE '^[[:space:]]*image:[[:space:]]*"?mysql(:|"|$)' "$f" || true)
done
for f in "${docker_files[@]}"; do
  while IFS= read -r hit; do
    ref="$(echo "${hit#*:}" | awk '{print $2}')"
    [ "$ref" = "$EXPECTED" ] || err "$f:${hit%%:*} 的 MySQL 底镜像是 $ref，应为 $EXPECTED"
  done < <(grep -niE '^FROM[[:space:]]+mysql(:|[[:space:]]|$)' "$f" || true)
done
while IFS= read -r f; do
  # mysql: 段里 image.repository 为 mysql 时，紧跟的 tag 要等于基准标签
  tag="$(awk '
    /^mysql:/ { inmysql = 1; next }
    /^[^[:space:]#]/ { inmysql = 0 }
    inmysql && /repository:[[:space:]]*"?mysql"?[[:space:]]*$/ { repo = 1; next }
    inmysql && repo && /tag:/ { t = $0; sub(/.*tag:[[:space:]]*/, "", t); gsub(/["[:space:]]/, "", t); print t; exit }
  ' "$f")"
  [ -z "$tag" ] || [ "$tag" = "$TAG" ] || err "$f 的 mysql.image.tag 是 $tag，应为 $TAG"
done < <(git ls-files -- 'deploy/helm/*values*.yaml')

# 2. 8.4 已删除的启动参数
while IFS= read -r hit; do
  err "8.4 不认识 --default-authentication-plugin（带着它 mysqld 起不来），改为 --mysql-native-password=ON：$hit"
done < <(git grep -nIE 'default[-_]authentication[-_]plugin' -- \
  '*docker-compose*.yml' '*docker-compose*.yaml' '*Dockerfile*' '*.cnf' 'deploy/helm/**' || true)

# 3. 带 MySQL 服务的 compose 要打开 mysql_native_password
for f in "${compose_files[@]}"; do
  grep -qE '^[[:space:]]*image:[[:space:]]*"?(mysql(:|"|$)|\$\{MYSQL_IMAGE)' "$f" || continue
  grep -qE '^[[:space:]]*-[[:space:]]*--mysql-native-password=ON[[:space:]]*$' "$f" \
    || err "$f 的 MySQL 要加启动参数 --mysql-native-password=ON（兼容 8.0 建的老数据卷里的 mysql_native_password 账号）"
done

# 4. 不再用 mysql_native_password 建账号
while IFS= read -r hit; do
  err "不要再用 mysql_native_password 建或改账号（8.4 默认不加载，9.0 删除），用默认的 caching_sha2_password：$hit"
done < <(git grep -nIiE 'IDENTIFIED[[:space:]]+WITH[[:space:]]+mysql_native_password' -- '*.sh' '*.sql' '*Dockerfile*' \
  ':(exclude)scripts/dev/check-mysql.sh' || true)

# 5. 体验镜像的内存
cnf=scripts/docker/allinone/mysql.cnf
if [ -f "$cnf" ]; then
  grep -qE '^[[:space:]]*innodb_log_buffer_size[[:space:]]*=' "$cnf" \
    || err "$cnf 要显式设置 innodb_log_buffer_size（8.4 默认 64M，体验镜像要保持小内存）"
fi

if [ "$fail" -ne 0 ]; then
  echo "MySQL 检查未通过" >&2
  exit 1
fi
echo "MySQL 检查通过"
