#!/usr/bin/env bash
# 检查版本号是否都与根目录 VERSION 一致（CI 的 lint 步骤会跑；只读，不改文件）。
#
# 用法：
#   scripts/dev/check-version.sh [仓库根目录]
#   根目录默认为本脚本所在仓库；私有仓库里调用 submodule 的这份：community/scripts/dev/check-version.sh .
#
# 自动识别布局：开发分支（有 ee/repo/）、公开仓库、私有仓库（有 community/ submodule）。检查：
#   1. VERSION 存在且格式为 x.y.z
#   2. 根 pom（开发分支另有 ee/repo/pom.xml）的 <revision> = VERSION；本项目 pom 的 <version>、
#      com.opsflow 父 pom 的 <version> 只能写 ${revision}
#   3. Dockerfile 的 ARG OPSFLOW_VERSION 不能写具体版本
#   4. 本项目镜像引用（opsflow*:x.y.z，如 compose 默认值）的版本 = VERSION
#   5. 私有仓库：VERSION = community/VERSION；CI tag 构建时 tag = v<VERSION>
#   6. Helm chart（deploy/helm/opsflow/Chart.yaml；私有仓库查 community/ 里的）的 version、appVersion = VERSION
# 不检查：UPGRADE 升级说明（会提到其他版本）、docs/licensing/（功能边界说明）、*.env.example（不读）。
set -euo pipefail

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

# 1. VERSION
VERSION="$(tr -d '[:space:]' < VERSION 2>/dev/null || true)"
if ! echo "$VERSION" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$'; then
  echo "VERSION 不存在或格式不是 x.y.z：${VERSION:-空}" >&2
  exit 1
fi
echo "检查版本号（$LAYOUT，VERSION $VERSION）"

# 2. pom
revision_poms=(pom.xml)
[ "$LAYOUT" = "开发分支" ] && revision_poms+=(ee/repo/pom.xml)
for pom in "${revision_poms[@]}"; do
  revs="$(sed -n 's#.*<revision>\([^<]*\)</revision>.*#\1#p' "$pom")"
  [ "$(printf '%s\n' "$revs" | grep -c .)" -eq 1 ] || { err "$pom 应有且只有一个 <revision>：$(echo "$revs" | tr '\n' ' ')"; continue; }
  [ "$revs" = "$VERSION" ] || err "$pom 的 <revision> 是 $revs，应为 $VERSION"
done
while IFS= read -r pom; do
  # 只看 pom 头部（遇到 properties / dependencies / modules / build 等就停），
  # 本项目 <version> 和 com.opsflow 父 pom 的 <version> 只能是 ${revision}
  bad="$(awk '
    /<(properties|dependencyManagement|dependencies|modules|build|profiles)>/ { exit }
    /<parent>/ { inparent = 1; group = "" }
    inparent && /<groupId>/ { g = $0; sub(/.*<groupId>/, "", g); sub(/<\/groupId>.*/, "", g); group = g }
    /<version>/ {
      v = $0; sub(/.*<version>/, "", v); sub(/<\/version>.*/, "", v)
      if ((!inparent || group == "com.opsflow") && v != "${revision}") print NR ": " v
    }
    /<\/parent>/ { inparent = 0 }
  ' "$pom")"
  [ -z "$bad" ] || err "$pom 的版本应写 \${revision}：$bad"
done < <(git ls-files -- '*pom.xml')

# 3. Dockerfile
while IFS= read -r hit; do
  err "Dockerfile 的 ARG OPSFLOW_VERSION 不能写具体版本（构建时传 --build-arg）：$hit"
done < <(git grep -nE 'ARG[[:space:]]+OPSFLOW_VERSION=[0-9]' -- '*Dockerfile*' || true)

# 4. 本项目镜像引用
EXCLUDES=(
  ':(exclude)docs/UPGRADE.md'
  ':(exclude)docs/UPGRADE-EE.md'
  ':(exclude)ee/repo/docs/UPGRADE-EE.md'
  ':(exclude)docs/licensing'
  ':(exclude)*.env.example'
)
while IFS= read -r hit; do
  # 一行里可能有多处引用，逐个比对
  while IFS= read -r ref; do
    [ "${ref##*:}" = "$VERSION" ] || err "镜像版本应为 $VERSION：${hit%%:*}:$(echo "$hit" | cut -d: -f2) $ref"
  done < <(echo "${hit#*:*:}" | grep -oE 'opsflow(-[a-z]+)*:[0-9]+\.[0-9]+\.[0-9]+')
done < <(git grep -nIE '(^|[^A-Za-z0-9_.])opsflow(-[a-z]+)*:[0-9]+\.[0-9]+\.[0-9]+' -- . "${EXCLUDES[@]}" || true)

# 5. 私有仓库
if [ "$LAYOUT" = "私有仓库" ]; then
  core="$(tr -d '[:space:]' < community/VERSION 2>/dev/null || true)"
  [ "$core" = "$VERSION" ] || err "community/VERSION 是 ${core:-空（submodule 未初始化？）}，应为 $VERSION"
fi
if [ "${GITHUB_REF_TYPE:-}" = "tag" ] && [ "${GITHUB_REF_NAME:-}" != "v$VERSION" ]; then
  err "tag ${GITHUB_REF_NAME:-} 与 VERSION $VERSION 不一致，应为 v$VERSION"
fi

# 6. Helm chart
chart=deploy/helm/opsflow/Chart.yaml
[ "$LAYOUT" = "私有仓库" ] && chart="community/$chart"
if [ -f "$chart" ]; then
  chart_version="$(sed -n 's/^version:[[:space:]]*//p' "$chart" | tr -d '"[:space:]')"
  chart_app="$(sed -n 's/^appVersion:[[:space:]]*//p' "$chart" | tr -d '"[:space:]')"
  [ "$chart_version" = "$VERSION" ] || err "$chart 的 version 是 ${chart_version:-空}，应为 $VERSION"
  [ "$chart_app" = "$VERSION" ] || err "$chart 的 appVersion 是 ${chart_app:-空}，应为 $VERSION"
fi

if [ "$fail" -ne 0 ]; then
  echo "版本号检查未通过；在开发分支改版本请用 scripts/dev/bump-version.sh <版本>" >&2
  exit 1
fi
echo "版本号检查通过"
