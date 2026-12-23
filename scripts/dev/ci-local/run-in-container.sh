#!/usr/bin/env bash
# ci-local.sh 在容器里调用的执行脚本，不要直接在本机运行。
#
#   run-in-container.sh <项> [前端测试文件...]
#
# 项：check-version | shellcheck | frontend-checks | frontend-tests | backend
# 源码在只读挂载的 /src，文件清单在 /ci/files（NUL 分隔、相对路径）。先拷到容器内的临时目录再跑，
# 构建产物（target/ 等）只留在容器里，随容器删除，工作区不会多出文件。
# 命令与 .github/workflows/ci.yml、ee/repo/.github/workflows/ci.yml 保持一致，改 CI 时这里要同步。
set -euo pipefail

item="${1:?缺少要跑的项}"
shift

work="$(mktemp -d /tmp/opsflow-ci-local.XXXXXX)"
trap 'rm -rf "$work"' EXIT

rsync -a --from0 --files-from=/ci/files --ignore-missing-args /src/ "$work/"
cd "$work"
# check-version.sh 用 git ls-files / git grep，拷出来的副本要是个 git 仓库
git init -q
git add -A
git -c user.name=ci-local -c user.email=ci-local@localhost commit -q --no-verify -m "ci-local 快照"

# 开发分支（dev-ee）有企业版模块时，和企业版 CI 一样把它交给前端检查和前端测试
ext_args=()
if [ -d ee/core/src/main/resources/static/ext ]; then
  ext_args=(--ext-module ee/core)
fi

case "$item" in
  check-version)
    bash scripts/dev/check-version.sh
    bash scripts/dev/check-image-git.sh
    bash scripts/dev/check-mysql.sh
    bash scripts/dev/check-package-deploy.sh
    ;;
  shellcheck)
    shellcheck --version
    # 公开仓库 CI：scripts/ 下以 error 级别为门禁
    find scripts deploy -name '*.sh' -not -path '*/.data/*' -print0 | xargs -0 --no-run-if-empty shellcheck -S error
    # 企业版 CI：私有仓库的 scripts/（开发分支里是 ee/repo/scripts）以 warning 级别为门禁
    if [ -d ee/repo/scripts ]; then
      find ee/repo/scripts -name '*.sh' -print0 | xargs -0 --no-run-if-empty shellcheck -S warning
    fi
    ;;
  frontend-checks)
    status=0
    for check in check-i18n check-html-escape check-routes check-required-mark check-global-names; do
      echo "==> $check"
      node "scripts/dev/$check.js" "${ext_args[@]}" || status=1
    done
    exit "$status"
    ;;
  frontend-tests)
    node scripts/dev/run-frontend-tests.js "${ext_args[@]}" "$@"
    ;;
  backend)
    java -version
    mvn -v
    mvn -B -ntp verify
    ;;
  *)
    echo "不认识的项：$item" >&2
    exit 2
    ;;
esac
