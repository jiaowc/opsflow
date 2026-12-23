#!/usr/bin/env bash
# 生成离线安装包：镜像打进包里，解压后运行脚本导入镜像并启动，全程不需要访问镜像仓库。
#
# 用法：scripts/release/package-offline.sh <版本> <amd64|arm64> [选项]
#   --mode <compose|docker>
#                         compose（默认）：Docker Compose 单机，自带 MySQL，install.sh 安装
#                         docker：docker 单服务，连已有的 MySQL，改好 config/application.yml 后 ./opsflow-docker.sh install
#   --image <镜像>        源镜像，默认 ghcr.io/jiaowc/opsflow:<版本>；本机没有该架构的镜像时自动 docker pull --platform
#   --mysql-image <镜像>  默认 mysql:8.4.13（和 docker-compose.yml 的 MySQL 一致，显式固定小版本；只用于 compose）。
#                         只接受 8.4 的小版本：compose 的启动参数 --mysql-native-password=ON 只有 8.4 认识
#   --out <目录>          输出目录，默认 ./dist
#   --allow-version-mismatch
#                         <版本> 必须等于仓库根目录 VERSION（安装模板和文档取自当前检出）；
#                         确实要用当前检出给别的版本打包时加这个选项跳过检查
# 发行版参数（默认是社区版）：
#   --name <名称>         compose 项目名和默认安装目录 /opt/<名称>，默认 opsflow
#   --pkg-name <前缀>     包名前缀，默认 opsflow-offline
#   --edition <版本名>    写在脚本提示和手册里的版本名（OpsFlow <版本名>），默认 社区版
#   --local-repo <仓库>   包里程序镜像的仓库名（标签固定为 <版本>），默认和源镜像相同
#   --license             保留模板里的 License 段落：compose 挂载 license/，docker 单服务带空的 license/
#   --docs-hook <脚本>    往包的 docs/ 里加文档：<脚本> <docs 目录> <版本> <社区版文档在线地址>
#   --usage-note <文字>   docs/USAGE.md 开头的说明（Markdown 一行），默认说明本文是社区版的功能说明
#   --scan-extra <正则>   包内文本自检时额外禁止出现的内容
#
# 产出 <out>/<前缀>-<版本>-linux-<arch>.tar.gz（compose）或 <out>/<前缀>-docker-<版本>-linux-<arch>.tar.gz（docker），
# 以及同名 .sha256。只在本机生成，不上传。兼容 macOS 自带的 bash 3.2。
#
# 模板在 deploy/offline/：占位符 __VERSION__ __ARCH__ __MYSQL_IMAGE__ __MYSQL_TAG__ __NAME__ __EDITION__
# __APP_REPO__ __APP_FILE__ __PKG_NAME__；独占一行的 @license-start / @license-else / @license-end（# 或 <!-- 开头）
# 包起来的段落只在带 / 不带 --license 时保留；行内 {{L:带 License 时的文字||不带时的文字}}（|| 后面可省略）。
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
TEMPLATE_DIR="$ROOT/deploy/offline"
DEFAULT_MYSQL_IMAGE="mysql:8.4.13"
DEFAULT_IMAGE_REPO="ghcr.io/jiaowc/opsflow"
# 单个包的上限：GitHub Release 单文件 2GB，留一点余量
MAX_PKG_BYTES=$((1900 * 1024 * 1024))

die() { echo "错误：$*" >&2; exit 1; }
info() { echo "==> $*"; }

[ "$#" -ge 2 ] || { sed -n '2,28p' "$0" | sed 's/^# \{0,1\}//'; exit 1; }
VERSION="$1"
ARCH="$2"
shift 2
SRC_IMAGE=""
MYSQL_IMAGE="$DEFAULT_MYSQL_IMAGE"
OUT="./dist"
ALLOW_VERSION_MISMATCH=0
MODE="compose"
NAME_ID="opsflow"
PKG_PREFIX="opsflow-offline"
EDITION="社区版"
LOCAL_REPO=""
LICENSE=0
DOCS_HOOK=""
USAGE_NOTE="离线包说明：本文是 OpsFlow 社区版的功能说明。"
SCAN_EXTRA=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --image) SRC_IMAGE="${2:?--image 需要参数}"; shift 2 ;;
    --mysql-image) MYSQL_IMAGE="${2:?--mysql-image 需要参数}"; shift 2 ;;
    --mode) MODE="${2:?--mode 需要参数}"; shift 2 ;;
    --out) OUT="${2:?--out 需要参数}"; shift 2 ;;
    --allow-version-mismatch) ALLOW_VERSION_MISMATCH=1; shift ;;
    --name) NAME_ID="${2:?--name 需要参数}"; shift 2 ;;
    --pkg-name) PKG_PREFIX="${2:?--pkg-name 需要参数}"; shift 2 ;;
    --edition) EDITION="${2:?--edition 需要参数}"; shift 2 ;;
    --local-repo) LOCAL_REPO="${2:?--local-repo 需要参数}"; shift 2 ;;
    --license) LICENSE=1; shift ;;
    --docs-hook) DOCS_HOOK="${2:?--docs-hook 需要参数}"; shift 2 ;;
    --usage-note) USAGE_NOTE="${2:?--usage-note 需要参数}"; shift 2 ;;
    --scan-extra) SCAN_EXTRA="${2:?--scan-extra 需要参数}"; shift 2 ;;
    *) die "未知参数：$1" ;;
  esac
done

echo "$VERSION" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$' || die "版本号格式应为 x.y.z：$VERSION"
if [ -f "$ROOT/VERSION" ]; then
  REPO_VERSION="$(tr -d '[:space:]' < "$ROOT/VERSION")"
  if [ "$REPO_VERSION" != "$VERSION" ]; then
    [ "$ALLOW_VERSION_MISMATCH" = 1 ] || die "版本 $VERSION 与仓库 VERSION（$REPO_VERSION）不一致；用当前检出给其他版本打包请加 --allow-version-mismatch"
    echo "警告：版本 $VERSION 与仓库 VERSION（$REPO_VERSION）不一致，已按 --allow-version-mismatch 继续" >&2
  fi
fi
case "$ARCH" in amd64|arm64) ;; *) die "架构只能是 amd64 或 arm64：$ARCH" ;; esac
case "$MODE" in compose|docker) ;; *) die "--mode 只能是 compose 或 docker：$MODE" ;; esac
case "$MYSQL_IMAGE" in
  *:latest|*:8|*:8.0|*:8.4|*:lts|*:innovation) die "MySQL 镜像要固定到小版本（如 ${DEFAULT_MYSQL_IMAGE}）：$MYSQL_IMAGE" ;;
  *:8.4.[0-9]*) ;;
  *:*) die "MySQL 镜像要是 8.4 的小版本（如 ${DEFAULT_MYSQL_IMAGE}；compose 的启动参数只适用于 8.4）：$MYSQL_IMAGE" ;;
  *) die "MySQL 镜像要带版本标签：$MYSQL_IMAGE" ;;
esac
echo "$NAME_ID" | grep -Eq '^[a-z0-9][a-z0-9_-]*$' || die "--name 只能用小写字母、数字、- 和 _：$NAME_ID"
echo "$PKG_PREFIX" | grep -Eq '^[a-z0-9][a-z0-9_.-]*$' || die "--pkg-name 只能用小写字母、数字、.、- 和 _：$PKG_PREFIX"
case "$EDITION" in *[#\\/]*|'') die "--edition 不能为空，也不能含 # / \\：$EDITION" ;; esac
[ -z "$DOCS_HOOK" ] || [ -f "$DOCS_HOOK" ] || die "--docs-hook 文件不存在：$DOCS_HOOK"
[ -n "$SRC_IMAGE" ] || SRC_IMAGE="$DEFAULT_IMAGE_REPO:$VERSION"
# 包里程序镜像的仓库名：默认去掉源镜像的标签（只去最后一个 / 之后的 :标签，保留仓库地址里的端口）
if [ -z "$LOCAL_REPO" ]; then
  last="${SRC_IMAGE##*/}"
  case "$last" in
    *:*) LOCAL_REPO="${SRC_IMAGE%:*}" ;;
    *) LOCAL_REPO="$SRC_IMAGE" ;;
  esac
fi
echo "$LOCAL_REPO" | grep -Eq '^[a-z0-9][a-z0-9._/:-]*$' || die "--local-repo 格式不对：$LOCAL_REPO"
case "${LOCAL_REPO##*/}" in *:*) die "--local-repo 不要带标签（标签固定为 <版本>）：$LOCAL_REPO" ;; esac
APP_FILE="${LOCAL_REPO##*/}"

if [ "$MODE" = compose ]; then
  TEMPLATES="docker-compose.yml env.example install.sh upgrade.sh rollback.sh lib.sh INSTALL.md"
else
  TEMPLATES="INSTALL-docker.md"
fi
for f in $TEMPLATES; do
  [ -f "$TEMPLATE_DIR/$f" ] || die "缺少模板 $TEMPLATE_DIR/$f"
done
CE_USAGE="$ROOT/docs/USAGE.md"
[ -f "$CE_USAGE" ] || die "缺少使用文档 $CE_USAGE"
if [ "$MODE" = docker ]; then
  for f in deploy/docker/opsflow-docker.sh config/application.yml scripts/release/lib-release.sh; do
    [ -f "$ROOT/$f" ] || die "缺少文件 $ROOT/$f"
  done
  # shellcheck source=scripts/release/lib-release.sh
  . "$ROOT/scripts/release/lib-release.sh"
fi
# 包里没有的社区版文档，链接改到公开仓库按版本 tag 固定的地址
DOCS_BASE_URL="https://github.com/jiaowc/opsflow/blob/v$VERSION"
command -v docker >/dev/null 2>&1 || die "需要 docker"
docker info >/dev/null 2>&1 || die "无法连接 Docker"
# containerd 镜像存储（Docker 29 新装默认）下，拉取其他架构的镜像后，不带 --platform 的 inspect / save 找不到它，
# 打出来的包也不可靠。只支持经典镜像存储（overlay2 等），检测到就直接报错
if docker info --format '{{.DriverStatus}}' 2>/dev/null | grep -q 'io.containerd.snapshotter'; then
  die "Docker 使用的是 containerd 镜像存储，打离线包需要经典镜像存储：在 /etc/docker/daemon.json 里设置 {\"features\": {\"containerd-snapshotter\": false}} 后重启 Docker（Docker Desktop 在设置里关闭 Use containerd for pulling and storing images）"
fi

if command -v sha256sum >/dev/null 2>&1; then
  sha256() { sha256sum "$@"; }
else
  sha256() { shasum -a 256 "$@"; }
fi

image_arch() { docker image inspect "$1" --format '{{.Os}}/{{.Architecture}}' 2>/dev/null || true; }
image_id() { docker image inspect "$1" --format '{{.Id}}' 2>/dev/null || true; }

# 确保本机有指定架构的镜像；没有就按平台拉取
ensure_image() {
  local ref="$1"
  if [ "$(image_arch "$ref")" != "linux/$ARCH" ]; then
    info "拉取 $ref（linux/$ARCH）"
    docker pull -q --platform "linux/$ARCH" "$ref" >/dev/null || die "拉取失败：$ref（私有镜像请先用有权限的账号 docker login）"
  fi
  [ "$(image_arch "$ref")" = "linux/$ARCH" ] || die "$ref 的架构是 $(image_arch "$ref")，不是 linux/$ARCH"
}

# 拉取其他架构会改写本机同名标签，结束时恢复成原来的镜像
RESTORE_TAGS=""
remember_tag() {
  local ref="$1" id
  id="$(image_id "$ref")"
  RESTORE_TAGS="$RESTORE_TAGS $ref=${id:-none}"
}
restore_tags() {
  local item ref id
  for item in $RESTORE_TAGS; do
    ref="${item%=*}"
    id="${item##*=}"
    if [ "$id" = "none" ]; then
      [ "$(image_id "$ref")" = "" ] || docker image rm "$ref" >/dev/null 2>&1 || true
    elif [ "$(image_id "$ref")" != "$id" ]; then
      docker tag "$id" "$ref" >/dev/null 2>&1 || true
    fi
  done
}
STAGE=""
cleanup() {
  restore_tags
  [ -z "$STAGE" ] || rm -rf "$STAGE"
}
trap cleanup EXIT

APP_TAG="$LOCAL_REPO:$VERSION"
if [ "$MODE" = compose ]; then
  NAME="$PKG_PREFIX-$VERSION-linux-$ARCH"
else
  NAME="$PKG_PREFIX-docker-$VERSION-linux-$ARCH"
fi
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"
[ ! -e "$OUT/$NAME.tar.gz" ] || die "$OUT/$NAME.tar.gz 已存在，请先移走"

remember_tag "$SRC_IMAGE"
[ "$APP_TAG" = "$SRC_IMAGE" ] || remember_tag "$APP_TAG"
ensure_image "$SRC_IMAGE"
if [ "$MODE" = compose ]; then
  remember_tag "$MYSQL_IMAGE"
  ensure_image "$MYSQL_IMAGE"
fi

label_version="$(docker image inspect "$SRC_IMAGE" --format '{{index .Config.Labels "org.opencontainers.image.version"}}' 2>/dev/null || true)"
[ "$label_version" = "$VERSION" ] || die "$SRC_IMAGE 的版本标签是 ${label_version:-空}，与 $VERSION 不一致"
app_id="$(image_id "$SRC_IMAGE")"
mysql_id=""
[ "$MODE" != compose ] || mysql_id="$(image_id "$MYSQL_IMAGE")"
docker tag "$app_id" "$APP_TAG"

STAGE="$(mktemp -d "$OUT/.stage.XXXXXX")"
PKG="$STAGE/$NAME"
mkdir -p "$PKG/images"

info "导出程序镜像 $APP_TAG（来源 $SRC_IMAGE，${app_id:7:12}）"
docker save -o "$PKG/images/$APP_FILE-$VERSION.tar" "$APP_TAG"
MYSQL_TAG="${MYSQL_IMAGE##*:}"
if [ "$MODE" = compose ]; then
  info "导出 $MYSQL_IMAGE（${mysql_id:7:12}）"
  docker save -o "$PKG/images/mysql-$MYSQL_TAG.tar" "$MYSQL_IMAGE"
fi

# 渲染模板：条件段落、行内条件、占位符（取值经环境变量传给 perl，不做转义）
render() {
  R_LICENSE="$LICENSE" R_VERSION="$VERSION" R_ARCH="$ARCH" R_MYSQL_IMAGE="$MYSQL_IMAGE" R_MYSQL_TAG="$MYSQL_TAG" \
  R_NAME="$NAME_ID" R_EDITION="$EDITION" R_APP_REPO="$LOCAL_REPO" R_APP_FILE="$APP_FILE" R_PKG_NAME="$PKG_PREFIX" \
  perl -e '
    my $lic = $ENV{R_LICENSE} eq "1";
    my $mode = 0;   # 0 普通，1 在 License 段落里，2 在 else 段落里
    my %v = map { $_ => $ENV{"R_$_"} } qw(VERSION ARCH MYSQL_IMAGE MYSQL_TAG NAME EDITION APP_REPO APP_FILE PKG_NAME);
    while (my $line = <STDIN>) {
      if ($line =~ /^\s*(?:#|<!--)\s*\@license-(start|else|end)\b/) {
        my $k = $1;
        if ($k eq "start") { die "第 $. 行：\@license-start 不能嵌套\n" if $mode; $mode = 1 }
        elsif ($k eq "else") { die "第 $. 行：\@license-else 前面没有 \@license-start\n" unless $mode == 1; $mode = 2 }
        else { die "第 $. 行：\@license-end 前面没有 \@license-start\n" unless $mode; $mode = 0 }
        next;
      }
      next if ($mode == 1 && !$lic) || ($mode == 2 && $lic);
      $line =~ s/\{\{L:(.*?)(?:\|\|(.*?))?\}\}/$lic ? $1 : (defined $2 ? $2 : "")/ge;
      $line =~ s/__(VERSION|ARCH|MYSQL_IMAGE|MYSQL_TAG|NAME|EDITION|APP_REPO|APP_FILE|PKG_NAME)__/$v{$1}/g;
      print $line;
    }
    die "\@license-start 没有对应的 \@license-end\n" if $mode;
  ' < "$1" > "$2" || die "渲染模板失败：$1"
}
if [ "$MODE" = compose ]; then
  render "$TEMPLATE_DIR/docker-compose.yml" "$PKG/docker-compose.yml"
  render "$TEMPLATE_DIR/env.example" "$PKG/.env.example"
  render "$TEMPLATE_DIR/INSTALL.md" "$PKG/INSTALL.md"
  for f in install.sh upgrade.sh rollback.sh lib.sh; do
    render "$TEMPLATE_DIR/$f" "$PKG/$f"
  done
  chmod 755 "$PKG/install.sh" "$PKG/upgrade.sh" "$PKG/rollback.sh"
  chmod 644 "$PKG/lib.sh" "$PKG/docker-compose.yml" "$PKG/.env.example" "$PKG/INSTALL.md" "$PKG"/images/*.tar
else
  # docker 单服务：启停脚本（默认镜像换成包里的标签）+ 配置模板（+ 空的 license/）
  mkdir -p "$PKG/config"
  [ "$LICENSE" != 1 ] || mkdir -p "$PKG/license"
  cp "$ROOT/deploy/docker/opsflow-docker.sh" "$PKG/opsflow-docker.sh"
  set_default_image "$PKG/opsflow-docker.sh" "$LOCAL_REPO" "$VERSION"
  cp "$ROOT/config/application.yml" "$PKG/config/application.yml"
  render "$TEMPLATE_DIR/INSTALL-docker.md" "$PKG/INSTALL.md"
  chmod 755 "$PKG/opsflow-docker.sh"
  [ "$LICENSE" != 1 ] || chmod 755 "$PKG/license"
  chmod 600 "$PKG/config/application.yml"
  chmod 644 "$PKG/INSTALL.md" "$PKG"/images/*.tar
fi

# ---------- 使用文档 ----------
mkdir -p "$PKG/docs"
# 功能说明：指向包外文档的相对链接改成公开仓库 v<版本> 的在线地址（../ 开头的相对仓库根，其余相对 docs/）
{
  printf '> %s\n' "$USAGE_NOTE"
  printf '> 安装、升级、备份以安装目录里的 INSTALL.md 为准。文中指向其他文档的链接是在线地址，离线时打不开可以忽略。\n\n'
  BASE="$DOCS_BASE_URL" perl -pe '
    s{\]\((?!https?://|mailto:|#)([^)\s#]+)(#[^)\s]*)?\)}{
      my ($t, $a) = ($1, defined $2 ? $2 : "");
      $t =~ s{^\.\./}{} ? "]($ENV{BASE}/$t$a)" : "]($ENV{BASE}/docs/$t$a)"
    }ge' "$CE_USAGE"
} > "$PKG/docs/USAGE.md"
if [ -n "$DOCS_HOOK" ]; then
  bash "$DOCS_HOOK" "$PKG/docs" "$VERSION" "$DOCS_BASE_URL" || die "--docs-hook 执行失败：$DOCS_HOOK"
fi
chmod 644 "$PKG"/docs/*.md
# 包里的文档不能再有指向包外的相对链接
# 一条相对链接都没有时 grep 返回 1，不能让 pipefail 当成失败
broken="$(cd "$PKG/docs" && { grep -noE '\]\([^)]+\)' ./*.md || true; } | { grep -vE '\]\((https?://|mailto:|#)' || true; } \
  | while IFS= read -r m; do t="${m#*](}"; t="${t%)}"; t="${t%%#*}"; [ -f "$t" ] || echo "  $m"; done)"
[ -z "$broken" ] || { echo "$broken" >&2; die "使用文档里有指向包外的相对链接"; }

cat > "$PKG/VERSION" <<EOF
VERSION=$VERSION
ARCH=$ARCH
APP_IMAGE=$APP_TAG
APP_IMAGE_ID=$app_id
MODE=$MODE
MYSQL_IMAGE=${mysql_id:+$MYSQL_IMAGE}
MYSQL_IMAGE_ID=$mysql_id
BUILT_AT=$(date -u +%Y-%m-%dT%H:%M:%SZ)
EOF
chmod 644 "$PKG/VERSION"

# 自检：包里的文本不能出现镜像仓库地址、代码仓库地址，也不能带口令或密钥。
# 例外：程序镜像自己的仓库名（<仓库>:），以及使用文档里指向公开仓库 v<版本> 的在线链接（先去掉再检查）
SCAN='ghcr\.io|github\.com|jiaowc|BEGIN [A-Z ]*PRIVATE KEY'
[ -z "$SCAN_EXTRA" ] || SCAN="$SCAN|$SCAN_EXTRA"
hits="$(cd "$PKG" && grep -rnIE --exclude-dir=images "$SCAN" . \
  | ALLOW1="$DOCS_BASE_URL/" ALLOW2="$LOCAL_REPO:" perl -pe 's/\Q$ENV{ALLOW1}\E//g; s/\Q$ENV{ALLOW2}\E//g' \
  | grep -E "$SCAN" || true)"
# shellcheck disable=SC2001  # 只替换每行开头的 ./，参数展开做不到按行首锚定
[ -z "$hits" ] || { echo "$hits" | sed 's#^\./#  #' >&2; die "包内文本出现不该出现的内容"; }
if [ -f "$PKG/.env.example" ] && grep -E '^(MYSQL_ROOT_PASSWORD|MYSQL_PASSWORD|OPSFLOW_SECRET_KEY|OPSFLOW_WEBHOOK_SECRET)=.' "$PKG/.env.example" >/dev/null; then
  die "配置模板里不能有口令或密钥的值"
fi
if grep -rnE --exclude-dir=images '__[A-Z_]*__|\{\{L:|@license-(start|else|end)' "$PKG" >/dev/null; then
  die "模板占位符或条件标记没有全部替换"
fi

(cd "$PKG" && find . -type f | sed 's#^\./##' | LC_ALL=C sort | while IFS= read -r f; do sha256 "$f"; done) > "$STAGE/SHA256SUMS"
mv "$STAGE/SHA256SUMS" "$PKG/SHA256SUMS"
chmod 644 "$PKG/SHA256SUMS"

info "打包 $NAME.tar.gz"
if tar --version 2>/dev/null | grep -q bsdtar; then
  COPYFILE_DISABLE=1 tar --no-xattrs --uid 0 --gid 0 -C "$STAGE" -czf "$OUT/$NAME.tar.gz" "$NAME"
else
  tar --owner=0 --group=0 --numeric-owner -C "$STAGE" -czf "$OUT/$NAME.tar.gz" "$NAME"
fi
size="$(wc -c < "$OUT/$NAME.tar.gz" | tr -d ' ')"
if [ "$size" -gt "$MAX_PKG_BYTES" ]; then
  rm -f "$OUT/$NAME.tar.gz"
  die "$NAME.tar.gz 有 $((size / 1024 / 1024))MB，超过 GitHub Release 单文件上限（按 1900MB 检查），已删除"
fi
(cd "$OUT" && sha256 "$NAME.tar.gz" > "$NAME.tar.gz.sha256")

echo
echo "完成：$OUT/$NAME.tar.gz（$(du -h "$OUT/$NAME.tar.gz" | awk '{print $1}')）"
echo "  程序镜像 $APP_TAG ← $SRC_IMAGE（${app_id:7:12}，linux/$ARCH）"
[ -z "$mysql_id" ] || echo "  MySQL 镜像 $MYSQL_IMAGE（${mysql_id:7:12}，linux/$ARCH）"
echo "  SHA256：$(awk '{print $1}' "$OUT/$NAME.tar.gz.sha256")"
