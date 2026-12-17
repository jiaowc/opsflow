#!/usr/bin/env bash
# 把已打好的 Helm chart 包推到 OCI 仓库，失败时对同一个包重试，推完再拉一次核对。CI 的 chart 任务和本地验证共用。
#
# 用法：
#   scripts/release/push-chart.sh <chart 包 .tgz> <OCI 仓库，如 oci://ghcr.io/owner/charts> [传给 helm push / helm show 的额外参数，如 --plain-http]
#
# 为什么要重试：helm（3.18 起，含 4.x）推送时先按 digest 推清单，紧接着按 digest 读回、再按版本号打 tag。
# ghcr 偶尔在读回这一步对刚写入的清单返回 404，helm 报
#   failed to perform "Tag" on destination: sha256:...: not found
# 这时清单其实已经在仓库里，只差 tag。对同一个包重推是幂等的：已有的 blob 和清单会跳过，只补打 tag。
# 一定要用同一个包重推：重新 helm package 会因时间戳不同得到新的 digest，又会遇到同样的问题。
#
# 环境变量：RETRY_DELAYS 每次失败后等待的秒数（空格分隔，个数即重试次数），默认 "10 20 30 40"，即最多推 5 次。
# 需要事先 helm registry login。
set -euo pipefail

if [ "$#" -lt 2 ]; then
    echo "用法: $0 <chart 包 .tgz> <oci://仓库> [helm 额外参数...]" >&2
    exit 2
fi

PKG="$1"
REPO="${2%/}"
shift 2
EXTRA=("$@")
RETRY_DELAYS="${RETRY_DELAYS:-10 20 30 40}"

[ -f "$PKG" ] || { echo "找不到 chart 包: $PKG" >&2; exit 2; }
case "$REPO" in
    oci://*) ;;
    *) echo "仓库地址要以 oci:// 开头: $REPO" >&2; exit 2 ;;
esac

# 包里的 chart 名和版本，用于推完核对
META="$(helm show chart "$PKG")"
NAME="$(printf '%s\n' "$META" | awk '/^name:/ {print $2; exit}')"
VERSION="$(printf '%s\n' "$META" | awk '/^version:/ {print $2; exit}')"
[ -n "$NAME" ] && [ -n "$VERSION" ] || { echo "读不到 chart 名或版本: $PKG" >&2; exit 1; }

read -r -a delays <<< "$RETRY_DELAYS"
total=$(( ${#delays[@]} + 1 ))
attempt=1
while true; do
    echo "推送 $PKG 到 $REPO（第 $attempt/$total 次）"
    if helm push "$PKG" "$REPO" ${EXTRA[@]+"${EXTRA[@]}"}; then
        break
    fi
    if [ "$attempt" -ge "$total" ]; then
        echo "推送失败，已试 $total 次" >&2
        exit 1
    fi
    wait_s="${delays[$((attempt - 1))]}"
    echo "第 $attempt 次推送失败，${wait_s} 秒后用同一个包重试" >&2
    sleep "$wait_s"
    attempt=$((attempt + 1))
done

# 核对：按版本号能从仓库拉到，且版本与包一致
PULLED="$(helm show chart "$REPO/$NAME" --version "$VERSION" ${EXTRA[@]+"${EXTRA[@]}"})"
if ! printf '%s\n' "$PULLED" | grep -qx "version: $VERSION"; then
    echo "核对失败：从 $REPO/$NAME 拉到的版本不是 $VERSION" >&2
    exit 1
fi
echo "核对通过：$REPO/$NAME:$VERSION 可以拉取"
