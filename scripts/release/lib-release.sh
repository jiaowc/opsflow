# 发布打包脚本共用的函数（被 source，不单独执行）。
# 调用方需要先定义 die（打印错误并退出）。
#
# set_default_image <文件> <镜像名，不带版本> <版本>
#   把文件里的默认镜像 ${OPSFLOW_IMAGE:-<任意>} 换成 <镜像名>:<版本>，并确认替换成功。
#   用于 deploy/docker/opsflow-docker.sh 和 deploy/compose/docker-compose.yml。
# shellcheck shell=bash

set_default_image() {
    local file="$1" image="$2" version="$3"
    IMG="${image}:${version}" perl -pi -e 's#(\$\{OPSFLOW_IMAGE:-)[^}]+(\})#$1$ENV{IMG}$2#' "${file}"
    grep -qF "\${OPSFLOW_IMAGE:-${image}:${version}}" "${file}" || die "${file} 的默认镜像没有替换成 ${image}:${version}"
}
