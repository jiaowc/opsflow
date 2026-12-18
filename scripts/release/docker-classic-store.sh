#!/usr/bin/env bash
# 把 CI 运行机的 Docker 改成经典镜像存储（overlay2 等），打离线安装包前运行。
#
# 运行机的 Docker 默认用 containerd 镜像存储：拉取其他架构的镜像后，不带 --platform 的 inspect / save 找不到它
# （企业版 1.0.0 首次发版时 arm64 离线包因此失败）。改回经典存储，和本地打包的行为一致。
# 会重启 Docker（需要 sudo），只在 CI 的一次性运行机上用，不要在自己的机器上执行。
set -euo pipefail

cfg=/etc/docker/daemon.json
sudo mkdir -p /etc/docker
if sudo test -s "${cfg}"; then sudo cat "${cfg}"; else echo '{}'; fi \
  | jq '.features["containerd-snapshotter"] = false' | sudo tee "${cfg}.new" >/dev/null
sudo mv "${cfg}.new" "${cfg}"
sudo systemctl restart docker
docker info --format '存储驱动 {{.Driver}} {{.DriverStatus}}'
if docker info --format '{{.DriverStatus}}' | grep -q 'io.containerd.snapshotter'; then
  echo "::error::Docker 仍在使用 containerd 镜像存储"
  exit 1
fi
