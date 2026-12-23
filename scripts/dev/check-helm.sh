#!/usr/bin/env bash
# Helm chart 静态检查：lint、各组测试 values 渲染、预期失败的配置、Pod Security restricted 级别、
# 以及（装了 kubeconform 时）按 Kubernetes API schema 校验渲染结果。不连接集群。
#
# 依赖：helm（3.14+ 或 4.x）、ruby（只用标准库，解析渲染结果做 restricted 检查）；
#       kubeconform 可选，CI 里固定版本安装，本地没装时跳过并提示。
# 用法：scripts/dev/check-helm.sh [chart 目录]，默认 deploy/helm/opsflow；
#       环境变量 EXTRA_VALUES（空格分隔的 values 文件）：每个文件叠加在外部库测试配置上，追加一组渲染检查。
# 环境变量：KUBE_VERSION 渲染和 schema 校验用的 Kubernetes 版本（默认 1.29.0，chart 支持的最低版本）。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CHART="${1:-$ROOT/deploy/helm/opsflow}"
TESTS="$ROOT/deploy/helm/tests"
KUBE_VERSION="${KUBE_VERSION:-1.29.0}"

command -v helm >/dev/null || { echo "未找到 helm" >&2; exit 1; }
command -v ruby >/dev/null || { echo "未找到 ruby（restricted 检查用）" >&2; exit 1; }

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

fail=0
err() { echo "FAIL: $*" >&2; fail=1; }

echo "== helm $(helm version --short)"

# restricted 级别检查（对应 Pod Security Standards 的 restricted 条目）。
# ruby 代码只用 ASCII：-e 的源码按当前 locale 解析，非 UTF-8 locale 下中文会报错
check_restricted() {
  ruby -ryaml -e '
    bad = []
    allowed_vols = %w[configMap csi downwardAPI emptyDir ephemeral persistentVolumeClaim projected secret]
    YAML.load_stream(File.read(ARGV[0])).compact.each do |doc|
      spec = case doc["kind"]
             when "Pod" then doc["spec"]
             when "Deployment", "StatefulSet", "DaemonSet", "Job", "ReplicaSet" then doc.dig("spec", "template", "spec")
             end
      next unless spec
      name = "#{doc["kind"]}/#{doc.dig("metadata", "name")}"
      psc = spec["securityContext"] || {}
      %w[hostNetwork hostPID hostIPC].each { |k| bad << "#{name}: #{k}" if spec[k] }
      (spec["volumes"] || []).each do |v|
        t = (v.keys - ["name"]).first
        bad << "#{name}: volume #{v["name"]} type #{t} not allowed" unless allowed_vols.include?(t)
      end
      bad << "#{name}: Pod runAsUser=0" if psc["runAsUser"] == 0
      ((spec["initContainers"] || []) + (spec["containers"] || [])).each do |c|
        cn = "#{name}/#{c["name"]}"
        sc = c["securityContext"] || {}
        bad << "#{cn}: privileged" if sc["privileged"]
        bad << "#{cn}: allowPrivilegeEscalation must be false" unless sc["allowPrivilegeEscalation"] == false
        drops = sc.dig("capabilities", "drop") || []
        bad << "#{cn}: capabilities.drop must include ALL" unless drops.include?("ALL")
        adds = sc.dig("capabilities", "add") || []
        bad << "#{cn}: capabilities.add may only be NET_BIND_SERVICE" unless (adds - ["NET_BIND_SERVICE"]).empty?
        run_non_root = sc.key?("runAsNonRoot") ? sc["runAsNonRoot"] : psc["runAsNonRoot"]
        bad << "#{cn}: runAsNonRoot must be true" unless run_non_root == true
        bad << "#{cn}: runAsUser=0" if sc["runAsUser"] == 0
        seccomp = (sc["seccompProfile"] || psc["seccompProfile"] || {})["type"]
        bad << "#{cn}: seccompProfile must be RuntimeDefault or Localhost" unless %w[RuntimeDefault Localhost].include?(seccomp)
        (c["ports"] || []).each { |p| bad << "#{cn}: hostPort" if p["hostPort"] }
      end
    end
    bad.each { |b| warn "  #{b}" }
    exit(bad.empty? ? 0 : 1)
  ' "$1"
}

# 映射里的重复键检查：ruby 的 YAML.load 对重复键静默取后一个，kubeconform、kubectl 等严格解析会直接拒绝。
# 这里用 Psych 的语法树逐个映射检查，不需要另装工具。同样只用 ASCII
check_duplicate_keys() {
  ruby -ryaml -e '
    bad = []
    walk = lambda do |node, path|
      case node
      when Psych::Nodes::Mapping
        seen = {}
        node.children.each_slice(2) do |k, v|
          key = k.respond_to?(:value) ? k.value : k.class.name
          bad << "#{path}: duplicate key #{key} (line #{k.start_line + 1})" if seen[key]
          seen[key] = true
          walk.call(v, "#{path}.#{key}")
        end
      when Psych::Nodes::Sequence
        node.children.each_with_index { |c, i| walk.call(c, "#{path}[#{i}]") }
      else
        (node.children || []).each { |c| walk.call(c, path) } if node.respond_to?(:children)
      end
    end
    Psych.parse_stream(File.read(ARGV[0])).children.each_with_index do |doc, i|
      walk.call(doc, "doc#{i}")
    end
    bad.each { |b| warn "  #{b}" }
    exit(bad.empty? ? 0 : 1)
  ' "$1"
}

# 检查器自测：已知含重复键的样例必须报错（回归：test Pod 的 labels 曾重复写 app.kubernetes.io/component）
printf 'metadata:\n  labels:\n    app.kubernetes.io/component: server\n    app.kubernetes.io/component: test\n' > "$WORK/dup-sample.yaml"
if check_duplicate_keys "$WORK/dup-sample.yaml" 2>/dev/null; then
  err "重复键检查没有发现样例里的重复键"
fi

KUBECONFORM=""
if command -v kubeconform >/dev/null; then
  KUBECONFORM="kubeconform"
else
  echo "（未安装 kubeconform，跳过 API schema 校验；CI 中会执行）"
fi

render() { # render <名称> <values 文件...>
  local name="$1"; shift
  local args=()
  for f in "$@"; do args+=(-f "$f"); done
  helm template opsflow "$CHART" --namespace opsflow --kube-version "$KUBE_VERSION" "${args[@]}" > "$WORK/$name.yaml"
}

# 1. lint（--strict：警告也算失败）
for f in "$TESTS"/values-external-db.yaml "$TESTS"/values-embedded-mysql.yaml; do
  if ! helm lint "$CHART" --strict --kube-version "$KUBE_VERSION" -f "$f" >"$WORK/lint.log" 2>&1; then
    cat "$WORK/lint.log" >&2; err "helm lint $(basename "$f")"
  fi
done
echo "ok  helm lint --strict"

# 2. 正常渲染的各组配置
groups=()
for f in "$TESTS"/values-*.yaml; do
  base="$(basename "$f" .yaml)"
  case "$base" in values-fail-*) continue ;; esac
  groups+=("$base:$f")
done
# 追加的 values 叠加在外部库配置之上渲染（例如企业版的 values 文件）
for extra in ${EXTRA_VALUES:-}; do
  groups+=("extra-$(basename "$extra" .yaml):$TESTS/values-external-db.yaml $extra")
done

for g in "${groups[@]}"; do
  name="${g%%:*}"; files="${g#*:}"
  # shellcheck disable=SC2086 # files 可能是 "a.yaml b.yaml"，需要拆开
  if ! render "$name" $files 2>"$WORK/$name.err"; then
    cat "$WORK/$name.err" >&2; err "渲染 ${name}"; continue
  fi
  if ! check_duplicate_keys "$WORK/$name.yaml"; then
    err "${name} 渲染结果有重复键"
  fi
  if ! check_restricted "$WORK/$name.yaml"; then
    err "${name} 不满足 Pod Security restricted"
  fi
  if [ -n "$KUBECONFORM" ]; then
    if ! "$KUBECONFORM" -strict -summary -kubernetes-version "$KUBE_VERSION" "$WORK/$name.yaml" >"$WORK/$name.kc" 2>&1; then
      cat "$WORK/$name.kc" >&2; err "kubeconform ${name}"
    fi
  fi
  echo "ok  渲染 ${name}（$(grep -c '^kind:' "$WORK/$name.yaml") 个资源）"
done

# 3. 关键不变量（以外部库配置为准）
out="$WORK/values-external-db.yaml"
grep -q '^  replicas: 1$' "$out" || err "Deployment 必须固定 1 个副本"
grep -q 'type: Recreate' "$out" || err "Deployment 必须用 Recreate"
grep -q 'helm.sh/resource-policy: keep' "$out" || err "数据 PVC 默认应带 keep 注解"
grep -A1 'livenessProbe:' "$out" | grep -q 'tcpSocket:' || err "存活探针应只检查端口（tcpSocket）"
grep -A2 'readinessProbe:' "$out" | grep -q 'path: /api/health' || err "就绪探针应走 /api/health"
grep -q 'name: OPSFLOW_SECRET_KEY$' "$out" || err "应注入 OPSFLOW_SECRET_KEY"
if grep -q 'kind: StatefulSet' "$out"; then err "未启用内置库时不应渲染 MySQL"; fi
# 回归：helm test 的 Pod 只能有一个 component 标签，且为 test
test_pod="$(awk '/^# Source: .*tests\/test-health.yaml/{p=1} p&&/^---/{exit} p' "$out")"
if [ "$(grep -c 'app.kubernetes.io/component:' <<<"$test_pod")" != 1 ] \
  || ! grep -q 'app.kubernetes.io/component: test' <<<"$test_pod"; then
  err "helm test Pod 的 component 标签应只有一个且为 test"
fi
echo "ok  关键不变量"

# 4. 预期失败的配置
for f in "$TESTS"/values-fail-*.yaml; do
  if helm template opsflow "$CHART" --kube-version "$KUBE_VERSION" -f "$f" >/dev/null 2>"$WORK/fail.err"; then
    err "$(basename "$f") 应渲染失败却成功了"
  else
    echo "ok  预期失败 $(basename "$f")：$(grep -v '^$' "$WORK/fail.err" | head -1 | cut -c1-100)"
  fi
done

# 5. chart 能打包
helm package "$CHART" --destination "$WORK/pkg" >/dev/null || err "helm package"
echo "ok  helm package"

if [ "$fail" -ne 0 ]; then
  echo "Helm chart 检查未通过" >&2
  exit 1
fi
echo "Helm chart 检查通过"
