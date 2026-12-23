#!/usr/bin/env bash
# MySQL 冒烟检查：起临时 MySQL 容器，用打好的 jar 跑 Flyway 迁移并启动，健康检查通过才算过（需要 Docker 和 Java 17）。
#
# 用法：
#   scripts/dev/check-mysql-smoke.sh --jar <opsflow.jar> [<场景>...]
#   私有仓库：community/scripts/dev/check-mysql-smoke.sh --jar <私有仓库打出的 jar>
#
# 场景（可以给多个，按顺序跑；不给时跑 bundled upgrade external external:<OLD_MYSQL_IMAGE>，CI 就是这样跑的）：
#   bundled[:<镜像>]    compose 自带 MySQL 新装：镜像和启动参数取 deploy/compose/docker-compose.yml（给了镜像就只换镜像）
#   upgrade[:<镜像>]    8.0 数据卷升级：先用 OLD_MYSQL_IMAGE + 8.0 的启动参数建库、迁移，
#                       再换成 compose 自带的 MySQL（镜像和参数同上）打开同一个卷，确认 root（健康检查用）和程序账号都能登录、
#                       迁移记录不变、程序能启动
#   external[:<镜像>]   外部 MySQL：只带字符集参数，账号用镜像默认的认证插件；不给镜像时用 compose 里的
#
# 环境变量：
#   JAVA              java 命令，默认 java（要 17 及以上）
#   OLD_MYSQL_IMAGE   upgrade 场景建原数据卷用的 MySQL，默认 mysql:8.0.46
#
# 只建名字带 opsflow-mysqlsmoke-<进程号> 的容器和卷，结束时（含失败、中断）全部删除；端口只绑 127.0.0.1 的随机端口。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
COMPOSE="${ROOT}/deploy/compose/docker-compose.yml"
OLD_MYSQL_IMAGE="${OLD_MYSQL_IMAGE:-mysql:8.0.46}"
# 建 MySQL 8.0 数据卷用的启动参数（账号认证插件是 mysql_native_password）
OLD_ARGS=(--character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci --default-authentication-plugin=mysql_native_password)
EXTERNAL_ARGS=(--character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci)
JAVA="${JAVA:-java}"
PREFIX="opsflow-mysqlsmoke-$$"

fail() { echo "失败：$*" >&2; exit 1; }
ok() { echo "  通过：$*"; }
usage() { sed -n '2,21p' "$0" | sed 's/^# \{0,1\}//'; exit 2; }

JAR=""
SCENARIOS=()
while [ "$#" -gt 0 ]; do
  case "$1" in
    --jar) JAR="${2:?--jar 需要参数}"; shift 2 ;;
    -h|--help) usage ;;
    -*) echo "未知参数：$1" >&2; usage ;;
    *) SCENARIOS+=("$1"); shift ;;
  esac
done
[ -n "$JAR" ] || usage
[ "${#SCENARIOS[@]}" -gt 0 ] || SCENARIOS=(bundled upgrade external "external:${OLD_MYSQL_IMAGE}")
[ -f "$JAR" ] || fail "找不到 jar：$JAR"
JAR="$(cd "$(dirname "$JAR")" && pwd)/$(basename "$JAR")"
if ! command -v docker >/dev/null 2>&1 || ! docker info >/dev/null 2>&1; then fail "需要能连接的 Docker"; fi
"$JAVA" -version >/dev/null 2>&1 || fail "找不到 Java：$JAVA（用环境变量 JAVA 指定）"

TMP="$(mktemp -d)"
APP_PID=""
cleanup() {
  [ -z "$APP_PID" ] || kill "$APP_PID" >/dev/null 2>&1 || true
  docker ps -aq --filter "name=^${PREFIX}-" | xargs -r docker rm -f >/dev/null 2>&1 || true
  docker volume ls -q --filter "name=^${PREFIX}-" | xargs -r docker volume rm -f >/dev/null 2>&1 || true
  rm -rf "$TMP"
}
trap cleanup EXIT

# compose 文件里 mysql 服务的镜像（IMAGE 行）和启动参数（ARG 行）
compose_mysql() {
  awk '
    /^  mysql:/ { m = 1; next }
    /^  [a-z]/ { m = 0 }
    m && /^    image:/ { print "IMAGE " $2; next }
    m && /^    command:/ { c = 1; next }
    m && c && /^[[:space:]]*#/ { next }
    m && c && /^      - / { print "ARG " $2; next }
    m && c { c = 0 }
  ' "$COMPOSE"
}
BUNDLED_IMAGE="$(compose_mysql | sed -n 's/^IMAGE //p')"
BUNDLED_ARGS=()
while IFS= read -r a; do BUNDLED_ARGS+=("$a"); done < <(compose_mysql | sed -n 's/^ARG //p')
[ -n "$BUNDLED_IMAGE" ] && [ "${#BUNDLED_ARGS[@]}" -gt 0 ] || fail "没能从 $COMPOSE 读出 mysql 服务的镜像和启动参数"

ROOT_PW="$(openssl rand -hex 16)"
APP_PW="$(openssl rand -hex 16)"
SECRET_KEY="$(openssl rand -base64 32)"

free_port() { python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1]); s.close()'; }

# 起 MySQL：mysql_start <容器名> <卷名> <镜像> <参数>...；等 root 能经 TCP 登录（和 compose 健康检查同样的方式）
mysql_start() {
  local name="$1" vol="$2" image="$3" waited=0
  shift 3
  echo "  MySQL：$image $*"
  docker image inspect "$image" >/dev/null 2>&1 || docker pull -q "$image" >/dev/null || fail "拉不到镜像 $image"
  docker run -d --name "$name" -v "$vol:/var/lib/mysql" -p 127.0.0.1::3306 \
    -e MYSQL_ROOT_PASSWORD="$ROOT_PW" -e MYSQL_DATABASE=opsflow -e MYSQL_USER=opsflow -e MYSQL_PASSWORD="$APP_PW" \
    -e TZ=Asia/Shanghai "$image" "$@" >/dev/null
  until docker exec "$name" sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysqladmin ping -h 127.0.0.1 -uroot --silent' >/dev/null 2>&1; do
    if [ "$(docker inspect -f '{{.State.Running}}' "$name" 2>/dev/null)" != true ]; then
      docker logs --tail 20 "$name" >&2 || true
      fail "MySQL（$image）启动失败，容器已退出"
    fi
    if [ "$waited" -ge 180 ]; then
      docker logs --tail 20 "$name" >&2 || true
      docker exec "$name" sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysqladmin ping -h 127.0.0.1 -uroot' >&2 || true
      fail "MySQL（$image）180 秒内 root 没能登录"
    fi
    sleep 2
    waited=$((waited + 2))
  done
}

mysql_stop() { docker stop -t 60 "$1" >/dev/null && docker rm "$1" >/dev/null; }

# 在容器里用 root 执行 SQL，输出结果（无表头）
sql() { docker exec -i "$1" sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -h127.0.0.1 -N -B' <<<"$2"; }

# 程序账号能经 TCP 登录
app_login() {
  docker exec -e APP_PW="$APP_PW" "$1" sh -c 'MYSQL_PWD="$APP_PW" mysql -uopsflow -h127.0.0.1 -N -B -e "SELECT CURRENT_USER()"' >/dev/null 2>&1 \
    || { docker exec -e APP_PW="$APP_PW" "$1" sh -c 'MYSQL_PWD="$APP_PW" mysql -uopsflow -h127.0.0.1 -e "SELECT 1"' >&2 || true; fail "程序账号 opsflow 登录失败"; }
}

# 用 jar 连库启动，等健康检查通过后停掉：app_run <容器名> <标签>
app_run() {
  local name="$1" label="$2" db_port app_port dir waited=0
  db_port="$(docker port "$name" 3306/tcp | head -n 1 | sed 's/.*://')"
  app_port="$(free_port)"
  dir="$TMP/$label"
  mkdir -p "$dir/config"
  # 和部署包一样把外置配置放在 jar 旁边的 config/ 里，库地址等由下面的环境变量覆盖
  cp "${ROOT}/config/application.yml" "$dir/config/application.yml"
  (
    cd "$dir"
    DB_URL="jdbc:mysql://127.0.0.1:${db_port}/opsflow?useUnicode=true&characterEncoding=utf8&connectionCollation=utf8mb4_unicode_ci&serverTimezone=Asia/Shanghai" \
    DB_USERNAME=opsflow DB_PASSWORD="$APP_PW" OPSFLOW_SECRET_KEY="$SECRET_KEY" \
      exec "$JAVA" -Xms128m -Xmx512m -jar "$JAR" --server.port="$app_port" > app.log 2>&1
  ) &
  APP_PID=$!
  until curl -fsS "http://127.0.0.1:${app_port}/api/health" 2>/dev/null | grep -q '"status":"UP"'; do
    if ! kill -0 "$APP_PID" 2>/dev/null; then
      tail -n 40 "$dir/app.log" >&2
      fail "$label：程序启动失败（已退出）"
    fi
    if [ "$waited" -ge 240 ]; then
      tail -n 40 "$dir/app.log" >&2
      fail "$label：程序 240 秒内没有通过健康检查"
    fi
    sleep 2
    waited=$((waited + 2))
  done
  kill "$APP_PID" >/dev/null 2>&1 || true
  wait "$APP_PID" 2>/dev/null || true
  APP_PID=""
  [ "$(sql "$name" 'SELECT COUNT(*) FROM opsflow.flyway_schema_history WHERE success = 0')" = 0 ] || fail "$label：有执行失败的迁移"
  [ "$(sql "$name" 'SELECT COUNT(*) FROM opsflow.flyway_schema_history WHERE success = 1')" -gt 0 ] || fail "$label：没有迁移记录"
}

# 迁移记录摘要（版本和校验和），升级前后比对
schema_digest() { sql "$1" 'SELECT GROUP_CONCAT(CONCAT(version, ":", checksum) ORDER BY installed_rank) FROM opsflow.flyway_schema_history'; }

plugins() { sql "$1" "SELECT CONCAT(user, '@', host, '=', plugin) FROM mysql.user WHERE user IN ('root', 'opsflow') ORDER BY 1" | tr '\n' ' '; }

n=0
for scenario in "${SCENARIOS[@]}"; do
  n=$((n + 1))
  kind="${scenario%%:*}"
  image=""
  [ "$kind" = "$scenario" ] || image="${scenario#*:}"
  c="${PREFIX}-${n}"
  v="${PREFIX}-${n}"
  echo "== ${scenario}"
  case "$kind" in
    bundled)
      mysql_start "$c" "$v" "${image:-$BUNDLED_IMAGE}" "${BUNDLED_ARGS[@]}"
      app_login "$c"
      app_run "$c" "bundled-$n"
      ok "compose 自带 MySQL 新装：迁移成功、程序启动（账号：$(plugins "$c")）"
      ;;
    upgrade)
      mysql_start "$c" "$v" "$OLD_MYSQL_IMAGE" "${OLD_ARGS[@]}"
      app_run "$c" "upgrade-old-$n"
      before="$(schema_digest "$c")"
      echo "  升级前账号：$(plugins "$c")"
      mysql_stop "$c"
      mysql_start "$c" "$v" "${image:-$BUNDLED_IMAGE}" "${BUNDLED_ARGS[@]}"
      app_login "$c"
      [ "$(schema_digest "$c")" = "$before" ] || fail "升级后迁移记录变了"
      app_run "$c" "upgrade-new-$n"
      ok "原数据卷（$OLD_MYSQL_IMAGE）升级到 ${image:-$BUNDLED_IMAGE}：root 和程序账号能登录、迁移记录不变、程序启动（账号：$(plugins "$c")）"
      ;;
    external)
      mysql_start "$c" "$v" "${image:-$BUNDLED_IMAGE}" "${EXTERNAL_ARGS[@]}"
      app_login "$c"
      app_run "$c" "external-$n"
      ok "外部 MySQL ${image:-$BUNDLED_IMAGE}：迁移成功、程序启动（账号：$(plugins "$c")）"
      ;;
    *) fail "未知场景：$scenario" ;;
  esac
  docker rm -f "$c" >/dev/null
  docker volume rm -f "$v" >/dev/null
done
echo "MySQL 冒烟检查全部通过"
