#!/usr/bin/env bash
# 下载固定版本的 kubectl 并核对 sha256，构建镜像时用；四个 Dockerfile 的 kubectl 阶段都调用这里。
# kubectl 的版本和校验值只写在这个文件里，升级只改下面三个变量。
#
# 用法：install-kubectl.sh <amd64|arm64> <输出文件>
#
# 选 1.37：kubectl 官方支持和集群相差 1 个小版本，1.37 覆盖 1.36～1.38 的集群。
# 升级时：版本取 https://dl.k8s.io/release/stable-<小版本>.txt，
# 校验值取 https://dl.k8s.io/release/<版本>/bin/linux/<架构>/kubectl.sha256，
# 并同步 docs/deployment/DEPLOYMENT.md「直连 K8s 集群」里写的版本（check-image-git.sh 会核对）。
set -euo pipefail

KUBECTL_VERSION="v1.37.4"
KUBECTL_SHA256_AMD64="dbb78632a3ce9f64c5dbe98bf4200d3063ef67f806745cdf95caf0e1497f4ca8"
KUBECTL_SHA256_ARM64="266da77a984d697e61062c7e37ddfee81b95804913ea7e564a9188a04784d871"

if [ "$#" -ne 2 ]; then
  echo "用法：$0 <amd64|arm64> <输出文件>" >&2
  exit 1
fi
arch="$1"
out="$2"

case "$arch" in
  amd64) sha256="$KUBECTL_SHA256_AMD64" ;;
  arm64) sha256="$KUBECTL_SHA256_ARM64" ;;
  *) echo "不支持的架构：${arch:-（空，构建需要 BuildKit）}，只有 amd64、arm64" >&2; exit 1 ;;
esac

tmp="$(mktemp)"
trap 'rm -f "$tmp"' EXIT

curl -fsSL --retry 5 --retry-delay 5 --retry-all-errors --connect-timeout 15 \
  "https://dl.k8s.io/release/${KUBECTL_VERSION}/bin/linux/${arch}/kubectl" -o "$tmp"
if ! echo "${sha256}  ${tmp}" | sha256sum -c - >/dev/null; then
  echo "kubectl ${KUBECTL_VERSION} linux/${arch} 的 sha256 不对，停止构建" >&2
  exit 1
fi
# 0755：容器里以 opsflow 用户运行，也要能执行
install -m 0755 "$tmp" "$out"
echo "kubectl ${KUBECTL_VERSION} linux/${arch} 校验通过"
