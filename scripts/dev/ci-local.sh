#!/usr/bin/env bash
# 本地按 CI 环境跑测试：在 amd64 Ubuntu 24.04 + Node 24 + JDK 17 + google-chrome 的容器里，
# 跑与 GitHub CI（.github/workflows/ci.yml、ee/repo/.github/workflows/ci.yml）相同的检查和测试。
# 用于推 release 分支、往 dev-ee 合入之前，提前发现只在 Linux 上出现的问题（如字体宽度不同导致的前端用例失败）。
#
#   日常只跑与改动相关的测试文件（每个文件约半分钟）：
#   scripts/dev/ci-local.sh --test core/src/test/js/xxx.test.js   只跑指定的前端测试文件（可写多个，不跑 5 个检查）
#   scripts/dev/ci-local.sh lint                check-version.sh + check-image-git.sh + check-mysql.sh + check-package-deploy.sh + shellcheck + hadolint
#                                               （MySQL 冒烟 check-mysql-smoke.sh 要在容器里再起 Docker，不在这里跑，直接在本机执行）
#   scripts/dev/ci-local.sh helm                Helm chart 检查：check-helm.sh + 企业版 ee/repo/scripts/check-helm.sh（在本机跑，需要本机装 helm、ruby；
#                                               kubeconform 没装时跳过 schema 校验，CI 里会跑）
#
#   全量很慢（Apple 芯片上前端约 21 分钟、后端 20 分钟以上），一般交给 GitHub CI：
#   scripts/dev/ci-local.sh frontend            前端：5 个 check-*.js + 全部前端测试
#   scripts/dev/ci-local.sh backend             后端：mvn -B -ntp verify
#   scripts/dev/ci-local.sh                     全部：lint + helm + frontend + backend（不带参数时）
#   scripts/dev/ci-local.sh lint frontend       可以写多项
#
# 选项：
#   --ref <提交>        测试指定提交（git archive 导出），不指定时测试当前工作区（已跟踪文件 + 未被忽略的新文件，含未提交的改动）
#   --test <文件>       只跑这个前端测试文件（相对仓库根目录的路径，可写多次）
#   --artifacts <目录>  前端测试失败截图保存到这个目录（默认不保存）
#   --rebuild           不用缓存重新构建镜像（用于更新 Chrome 到当前 stable）
#   --cpus <N>          容器可用的 CPU 核数（默认 4，与 GitHub ubuntu-latest runner 一致，不超过 Docker 的核数）。
#                       node --test 同时跑的测试文件数 = 核数 - 1（每个文件一个 Chrome）；
#                       amd64 模拟下文件开得太多会互相抢 CPU，单个用例被拖到几分钟，跑得慢或超时时调小
#   -h, --help          显示本说明
#
# 镜像：opsflow-ci-local:<Dockerfile 内容哈希前 12 位>，Dockerfile 不变就不重建。
# Maven 本地仓库缓存在 Docker 具名 volume opsflow-ci-local-m2。
# 源码只读挂载进容器，拷到容器内的临时目录再跑，工作区里不会留下 target/ 等文件。
#
# 退出码：全部通过为 0；有任何一项失败为 1；参数或环境问题为 2。
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
CI_DIR="$SCRIPT_DIR/ci-local"
DOCKERFILE="$CI_DIR/Dockerfile"
IMAGE_REPO="opsflow-ci-local"
M2_VOLUME="opsflow-ci-local-m2"
PLATFORM="linux/amd64"
# 与两个 workflow 的 hadolint 步骤一致
HADOLINT_IMAGE="hadolint/hadolint:v2.12.0-debian"
# 与两个 workflow 的 test job 一致：Maven 下载遇到 429 / 503 时多重试几次
MAVEN_OPTS_CI="-Daether.connector.http.retryHandler.count=5 -Daether.connector.http.retryHandler.interval=10000 -Daether.connector.http.retryHandler.serviceUnavailable=429,503"

usage() {
  sed -n '2,/^set -euo pipefail/p' "${BASH_SOURCE[0]}" | sed '$d' | sed 's/^# \{0,1\}//'
}

die() {
  echo "$*" >&2
  exit 2
}

ref=""
artifacts=""
rebuild=0
cpus=4
tests=()
groups=()
while [ "$#" -gt 0 ]; do
  case "$1" in
    --ref)
      [ "$#" -ge 2 ] || die "--ref 后面要写提交"
      ref="$2"
      shift 2
      ;;
    --test)
      [ "$#" -ge 2 ] || die "--test 后面要写测试文件"
      tests+=("$2")
      shift 2
      ;;
    --artifacts)
      [ "$#" -ge 2 ] || die "--artifacts 后面要写目录"
      artifacts="$2"
      shift 2
      ;;
    --rebuild)
      rebuild=1
      shift
      ;;
    --cpus)
      [ "$#" -ge 2 ] || die "--cpus 后面要写核数"
      case "$2" in
        '' | *[!0-9]* | 0) die "--cpus 要写正整数：$2" ;;
      esac
      cpus="$2"
      shift 2
      ;;
    -h | --help)
      usage
      exit 0
      ;;
    lint | helm | frontend | backend | all)
      groups+=("$1")
      shift
      ;;
    *)
      die "不认识的参数：$1（用 -h 看用法）"
      ;;
  esac
done

command -v docker >/dev/null 2>&1 || die "找不到 docker"
docker info >/dev/null 2>&1 || die "docker 没有运行"
git -C "$ROOT" rev-parse --is-inside-work-tree >/dev/null 2>&1 || die "不是 git 仓库：$ROOT"
docker_cpus="$(docker info --format '{{.NCPU}}')"
if [ "$cpus" -gt "$docker_cpus" ]; then
  cpus="$docker_cpus"
fi

# 要跑的项（按顺序）
items=()
if [ "${#tests[@]}" -gt 0 ]; then
  [ "${#groups[@]}" -eq 0 ] || die "--test 只跑指定的前端测试文件，不能再写 lint / helm / frontend / backend / all"
  items=(frontend-tests)
else
  [ "${#groups[@]}" -gt 0 ] || groups=(all)
  for g in "${groups[@]}"; do
    case "$g" in
      lint) items+=(check-version shellcheck hadolint) ;;
      helm) items+=(helm) ;;
      frontend) items+=(frontend-checks frontend-tests) ;;
      backend) items+=(backend) ;;
      all) items+=(check-version shellcheck hadolint helm frontend-checks frontend-tests backend) ;;
    esac
  done
fi

# 测试文件统一成相对仓库根目录的路径（容器里在拷出来的副本根目录下执行）
rel_tests=()
for t in "${tests[@]+"${tests[@]}"}"; do
  case "$t" in
    "$ROOT"/*) t="${t#"$ROOT"/}" ;;
    /*) die "测试文件不在仓库里：$t" ;;
  esac
  rel_tests+=("$t")
done

tmp="$(mktemp -d "${TMPDIR:-/tmp}/opsflow-ci-local.XXXXXX")"
containers=()
# shellcheck disable=SC2329  # 由下面的 trap 调用
cleanup() {
  for c in "${containers[@]+"${containers[@]}"}"; do
    docker rm -f "$c" >/dev/null 2>&1 || true
  done
  rm -rf "$tmp"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# ---------- 源码 ----------
if [ -n "$ref" ]; then
  commit="$(git -C "$ROOT" rev-parse --verify --quiet "${ref}^{commit}")" || die "找不到提交：$ref"
  src="$tmp/src"
  mkdir -p "$src"
  git -C "$ROOT" archive "$commit" | tar -x -C "$src"
  (cd "$src" && find . -type f -print0) > "$tmp/files"
  desc="提交 $(git -C "$ROOT" rev-parse --short "$commit")"
else
  src="$ROOT"
  {
    git -C "$ROOT" ls-files -z --cached --recurse-submodules
    git -C "$ROOT" ls-files -z --others --exclude-standard
  } > "$tmp/files"
  desc="工作区（$(git -C "$ROOT" rev-parse --short HEAD)"
  if [ -n "$(git -C "$ROOT" status --porcelain)" ]; then
    desc="$desc，含未提交的改动）"
  else
    desc="$desc）"
  fi
fi
echo "==> 测试对象：$desc；容器 CPU ${cpus} 核（前端测试同时跑 $((cpus > 1 ? cpus - 1 : 1)) 个文件）"

# ---------- 镜像 ----------
hash="$(shasum -a 256 "$DOCKERFILE" 2>/dev/null || sha256sum "$DOCKERFILE")"
image="$IMAGE_REPO:${hash:0:12}"
need_container=0
for it in "${items[@]}"; do
  [ "$it" = hadolint ] || [ "$it" = helm ] || need_container=1
done
if [ "$need_container" -eq 1 ]; then
  if [ "$rebuild" -eq 1 ] || ! docker image inspect "$image" >/dev/null 2>&1; then
    echo "==> 构建镜像 $image（$PLATFORM；Apple 芯片上走模拟，首次需要几分钟）"
    build_args=(--platform "$PLATFORM" -t "$image")
    [ "$rebuild" -eq 0 ] || build_args+=(--no-cache --pull)
    start=$SECONDS
    docker build "${build_args[@]}" - < "$DOCKERFILE"
    echo "==> 镜像构建用时 $((SECONDS - start))s"
  fi
  echo "==> 镜像 $image，环境版本："
  docker run --rm --platform "$PLATFORM" "$image" cat /etc/opsflow-ci-local/versions | sed 's/^/    /'
fi

# ---------- 逐项执行 ----------
run_in_container() {
  local item="$1"
  shift
  local name="opsflow-ci-local-$$-$item"
  # 用 cpuset 限制核数：node --test 的默认并发按可用核数算（os.availableParallelism() - 1）
  local args=(run --rm --init --name "$name" --platform "$PLATFORM" --cpuset-cpus "0-$((cpus - 1))"
    -v "$src:/src:ro"
    -v "$tmp/files:/ci/files:ro"
    -v "$CI_DIR:/opt/ci-local:ro")
  case "$item" in
    backend)
      args+=(-v "$M2_VOLUME:/home/runner/.m2" -e "MAVEN_OPTS=$MAVEN_OPTS_CI")
      ;;
    frontend-tests)
      if [ -n "$artifacts" ]; then
        mkdir -p "$artifacts"
        args+=(-v "$(cd "$artifacts" && pwd):/artifacts" -e OPSFLOW_FRONTEND_TEST_ARTIFACTS=/artifacts)
      fi
      ;;
  esac
  containers+=("$name")
  docker "${args[@]}" "$image" bash /opt/ci-local/run-in-container.sh "$item" "$@"
}

run_hadolint() {
  local status=0 f
  # 公开仓库 CI 检查根目录 Dockerfile；企业版 CI 检查私有仓库根目录的 Dockerfile（开发分支里是 ee/repo/Dockerfile）
  for f in Dockerfile ee/repo/Dockerfile; do
    [ -f "$src/$f" ] || continue
    echo "hadolint $f"
    docker run --rm -i "$HADOLINT_IMAGE" hadolint --failure-threshold warning - < "$src/$f" || status=1
  done
  return "$status"
}

# Helm chart 检查在本机跑（容器镜像里没装 helm）：与两个 workflow 的 helm job 相同的两个脚本
run_helm() {
  local status=0
  command -v helm >/dev/null 2>&1 || { echo "本机没装 helm（CI 用的版本见 .github/workflows/ci.yml 的 helm job）"; return 2; }
  bash "$src/scripts/dev/check-helm.sh" || status=1
  if [ -f "$src/ee/repo/scripts/check-helm.sh" ]; then
    bash "$src/ee/repo/scripts/check-helm.sh" || status=1
  fi
  return "$status"
}

label() {
  case "$1" in
    helm) echo "Helm chart" ;;
    frontend-checks) echo "前端检查" ;;
    frontend-tests) echo "前端测试" ;;
    backend) echo "后端" ;;
    *) echo "$1" ;;
  esac
}

summary=()
failed=0
for it in "${items[@]}"; do
  echo
  echo "==> $(label "$it")"
  start=$SECONDS
  status=0
  if [ "$it" = hadolint ]; then
    run_hadolint || status=$?
  elif [ "$it" = helm ]; then
    run_helm || status=$?
  else
    run_in_container "$it" "${rel_tests[@]+"${rel_tests[@]}"}" || status=$?
  fi
  used=$((SECONDS - start))
  if [ "$status" -eq 0 ]; then
    summary+=("$(label "$it") 通过 ${used}s")
  else
    summary+=("$(label "$it") 失败(退出码 $status) ${used}s")
    failed=1
  fi
done

echo
line=""
for s in "${summary[@]}"; do
  line="${line:+$line；}$s"
done
echo "汇总（$desc）：$line"
exit "$failed"
