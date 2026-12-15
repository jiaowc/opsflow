#!/usr/bin/env bash
# 检查各镜像的运行层都装了 git（CI 的 lint 步骤会跑；只读，不改文件）。
#
# 平台进程要在本机执行 git ls-remote 取分支 / Tag（通用 Git 组件，以及 GitLab、GitHub 接口失败时的退回），
# 镜像里没有 git 会报 Cannot run program "git"。
#
# 用法：
#   scripts/dev/check-image-git.sh [仓库根目录]
#   私有仓库里调用 submodule 的这份：community/scripts/dev/check-image-git.sh .
#
# 检查（开发分支另查 ee/repo/ 下的同名文件）：
#   Dockerfile            最后一个阶段（运行层）的 apt-get install 含 git
#   Dockerfile.allinone   mysql-slim 阶段（运行层的文件系统来源）的 microdnf install 含 git-core
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "${1:-$SCRIPT_DIR/../..}" && pwd)"
cd "$ROOT"

failed=0

# 输出某个 Dockerfile 指定阶段的内容（续行已合并）；stage 为空表示最后一个阶段
stage_body() {
  local file="$1" stage="$2"
  sed -e ':a' -e '/\\$/N; s/\\\n/ /; ta' "$file" | awk -v want="$stage" '
    /^FROM[[:space:]]/ {
      n++; name = ""
      if (match($0, /[[:space:]][Aa][Ss][[:space:]]+[^[:space:]]+/)) {
        name = substr($0, RSTART, RLENGTH); sub(/^[[:space:]][Aa][Ss][[:space:]]+/, "", name)
      }
      keep = (want == "" || name == want)
      if (want == "") { buf = "" }
      next
    }
    keep { buf = buf $0 "\n" }
    END { printf "%s", buf }'
}

check() {
  local file="$1" stage="$2" pattern="$3" desc="$4"
  if [ ! -f "$file" ]; then
    return
  fi
  if stage_body "$file" "$stage" | grep -Eq "$pattern"; then
    echo "OK    $file：$desc"
  else
    echo "缺失  $file：$desc" >&2
    failed=1
  fi
}

APT_GIT='apt-get install[^&;]*[[:space:]]git([[:space:]]|$)'
DNF_GIT='microdnf install[^&;]*[[:space:]]git-core([[:space:]]|$)'

for dir in . ee/repo; do
  [ "$dir" = "." ] && prefix="" || prefix="$dir/"
  check "${prefix}Dockerfile" "" "$APT_GIT" "运行层 apt-get install git"
  check "${prefix}Dockerfile.allinone" "mysql-slim" "$DNF_GIT" "mysql-slim 阶段 microdnf install git-core"
done

if [ "$failed" -ne 0 ]; then
  echo "镜像运行层缺 git：平台取分支 / Tag 会报 Cannot run program \"git\"" >&2
  exit 1
fi
