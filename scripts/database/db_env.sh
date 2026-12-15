#!/usr/bin/env bash
# 数据库脚本共用：解析 OpsFlow 的 MySQL 连接信息，与应用启动时的取值规则一致。
#
# 用法（在其它脚本中 source 后调用）：
#   source "${PROJECT_DIR}/scripts/database/db_env.sh"
#   resolve_db_env "$PROFILE"     # PROFILE 已不再有作用（config/ 只有 application.yml），保留参数只为兼容旧调用
#
# 取值优先级（高 → 低）：
#   1. 环境变量 DB_HOST / DB_PORT / DB_NAME / DB_USER / DB_PASS（脚本传统变量名）
#   2. 环境变量 DB_URL / DB_USERNAME / DB_PASSWORD（与应用一致）
#   3. config/application.yml 中 ${KEY:默认值} 的默认值
#
# 结果写入：DB_HOST DB_PORT DB_NAME DB_USER DB_PASS DB_CONFIG_SOURCE

_DB_ENV_PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
_DB_ENV_CONFIG_DIR="${_DB_ENV_PROJECT_DIR}/config"

# 去掉 YAML 值两端空白与引号
_db_strip_yaml_value() {
  local v="$1"
  v="${v#"${v%%[![:space:]]*}"}"
  v="${v%"${v##*[![:space:]]}"}"
  if [[ "$v" == \"*\" && "$v" == *\" ]]; then
    v="${v:1:${#v}-2}"
  elif [[ "$v" == \'*\' && "$v" == *\' ]]; then
    v="${v:1:${#v}-2}"
  fi
  printf '%s' "$v"
}

# 读取 spring.datasource.<key>（只在 datasource 段内匹配）
_db_extract_ds() {
  local file="$1" key="$2"
  [ -f "$file" ] || return 0
  awk -v key="$key" '
    BEGIN { in_ds=0 }
    /^[[:space:]]*datasource:[[:space:]]*$/ { in_ds=1; next }
    in_ds && /^[^[:space:]#]/ { in_ds=0 }
    in_ds && $0 ~ "^[[:space:]]*" key ":" {
      sub("^[[:space:]]*" key ":[[:space:]]*", "", $0)
      print $0
      exit
    }
  ' "$file"
}

# 展开 ${KEY} / ${KEY:默认值}：环境变量 > 默认值
_db_resolve_placeholder() {
  local v="$1"
  if [[ "$v" =~ ^\$\{([A-Za-z_][A-Za-z0-9_]*)(:(.*))?\}$ ]]; then
    local name="${BASH_REMATCH[1]}" fallback="${BASH_REMATCH[3]}" has_default="${BASH_REMATCH[2]}"
    if [ -n "${!name:-}" ]; then
      printf '%s' "${!name}"
      return
    fi
    if [ -n "$has_default" ]; then
      printf '%s' "$fallback"
    fi
    return
  fi
  printf '%s' "$v"
}

# 读取 application.yml 中的 datasource 字段并展开占位符
_db_ds_value() {
  local key="$1" raw
  raw="$(_db_strip_yaml_value "$(_db_extract_ds "${_DB_ENV_CONFIG_DIR}/application.yml" "$key")")"
  _db_resolve_placeholder "$raw"
}

resolve_db_env() {
  local profile="${1:-}"
  if [ -n "$profile" ]; then
    echo "提示: --profile=${profile} 已不再有作用（config/ 只有 application.yml），数据库连接请用环境变量 DB_URL / DB_USERNAME / DB_PASSWORD 指定" >&2
  fi

  local url user pass
  url="$(_db_ds_value url)"
  user="$(_db_ds_value username)"
  pass="$(_db_ds_value password)"

  if [ -z "$url" ] && [ -z "${DB_HOST:-}" ]; then
    echo "未解析到数据库地址：请设置 DB_URL 或 DB_HOST" >&2
    return 1
  fi

  # 解析 jdbc:mysql://host:port/dbname?...
  local jdbc="${url#jdbc:mysql://}"
  jdbc="${jdbc#mysql://}"
  local hostport="${jdbc%%/*}" pathdb="${jdbc#*/}"
  local url_host="${hostport%%:*}" url_port="" url_db="${pathdb%%\?*}"
  if [[ "$hostport" == *:* ]]; then
    url_port="${hostport##*:}"
  fi

  DB_HOST="${DB_HOST:-${url_host:-127.0.0.1}}"
  DB_PORT="${DB_PORT:-${url_port:-3306}}"
  DB_NAME="${DB_NAME:-${url_db:-opsflow}}"
  DB_USER="${DB_USER:-${user:-root}}"
  DB_PASS="${DB_PASS:-$pass}"
  # shellcheck disable=SC2034  # 由调用方（migrate.sh 等）读取
  DB_CONFIG_SOURCE="环境变量 + config/application.yml"

  if [ -z "$DB_PASS" ]; then
    echo "未解析到数据库密码：请设置环境变量 DB_PASSWORD（或 DB_PASS）" >&2
    return 1
  fi
  return 0
}
