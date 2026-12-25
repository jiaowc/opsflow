#!/usr/bin/env bash
# 检查各镜像的运行层都装了 git 和 kubectl（CI 的 lint 步骤会跑；只读，不改文件）。
#
# 平台进程要在本机执行 git ls-remote 取分支 / Tag（通用 Git 组件，以及 GitLab、GitHub 接口失败时的退回），
# 镜像里没有 git 会报 Cannot run program "git"。直连 K8s 集群时还要在本机执行 kubectl。
#
# 用法：
#   scripts/dev/check-image-git.sh [仓库根目录]
#   私有仓库里调用 submodule 的这份：community/scripts/dev/check-image-git.sh .
#
# 检查（开发分支另查 ee/repo/ 下的同名文件）：
#   Dockerfile            最后一个阶段（运行层）的 apt-get install 含 git
#   Dockerfile.allinone   mysql-slim 阶段（运行层的文件系统来源）的 microdnf install 含 git-core
#   两个文件都查：kubectl 阶段用共用的 install-kubectl.sh 下载（版本和 sha256 只写在那里），运行层从该阶段拷入
# 另查部署文档里写的 kubectl 版本和 install-kubectl.sh 一致（没有这两个文件的目录跳过）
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
KUBECTL_GET='^RUN bash [^&;]*install-kubectl\.sh "\$\{TARGETARCH\}" /usr/local/bin/kubectl$'
KUBECTL_COPY='^COPY --from=kubectl /usr/local/bin/kubectl /usr/local/bin/kubectl$'

for dir in . ee/repo; do
  [ "$dir" = "." ] && prefix="" || prefix="$dir/"
  check "${prefix}Dockerfile" "" "$APT_GIT" "运行层 apt-get install git"
  check "${prefix}Dockerfile.allinone" "mysql-slim" "$DNF_GIT" "mysql-slim 阶段 microdnf install git-core"
  for name in Dockerfile Dockerfile.allinone; do
    check "${prefix}${name}" "kubectl" "$KUBECTL_GET" "kubectl 阶段用 install-kubectl.sh 下载并核对 sha256"
    check "${prefix}${name}" "" "$KUBECTL_COPY" "运行层拷入 kubectl"
  done
done

installer=scripts/docker/install-kubectl.sh
doc=docs/deployment/DEPLOYMENT.md
if [ -f "$installer" ] && [ -f "$doc" ]; then
  version="$(sed -n 's/^KUBECTL_VERSION="\(v[0-9.]*\)"$/\1/p' "$installer")"
  if [ -n "$version" ] && grep -qF "kubectl ${version#v}" "$doc"; then
    echo "OK    $doc：kubectl 版本与 $installer 一致（$version）"
  else
    echo "不一致  $doc 里没有「kubectl ${version#v}」（$installer 里的版本：${version:-读不到}）" >&2
    failed=1
  fi
fi

if [ "$failed" -ne 0 ]; then
  echo "镜像检查没过：缺 git 时取分支 / Tag 会报 Cannot run program \"git\"，缺 kubectl 时不能直连 K8s 集群" >&2
  exit 1
fi
