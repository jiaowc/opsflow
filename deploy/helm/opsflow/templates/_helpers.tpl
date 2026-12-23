{{/* chart 名称 */}}
{{- define "opsflow.name" -}}
{{- default .Chart.Name .Values.nameOverride | trunc 63 | trimSuffix "-" }}
{{- end }}

{{/* 资源全名：release 名已包含 chart 名时不再重复 */}}
{{- define "opsflow.fullname" -}}
{{- if .Values.fullnameOverride }}
{{- .Values.fullnameOverride | trunc 63 | trimSuffix "-" }}
{{- else }}
{{- $name := default .Chart.Name .Values.nameOverride }}
{{- if contains $name .Release.Name }}
{{- .Release.Name | trunc 63 | trimSuffix "-" }}
{{- else }}
{{- printf "%s-%s" .Release.Name $name | trunc 63 | trimSuffix "-" }}
{{- end }}
{{- end }}
{{- end }}

{{- define "opsflow.chart" -}}
{{- printf "%s-%s" .Chart.Name .Chart.Version | replace "+" "_" | trunc 63 | trimSuffix "-" }}
{{- end }}

{{/*
标签分层，任何资源的 labels 只 include 一个完整的组合，避免同一个键出现两次
（重复键在严格的 YAML 解析下会被拒绝，例如 kubeconform）：
  opsflow.baseLabels      chart / version / managed-by + name / instance，不含 component
  opsflow.labels          baseLabels + component: server（应用的资源）
  opsflow.testLabels      baseLabels + component: test（helm test 的 Pod）
*/}}
{{- define "opsflow.baseLabels" -}}
helm.sh/chart: {{ include "opsflow.chart" . }}
{{ include "opsflow.instanceLabels" . }}
app.kubernetes.io/version: {{ .Chart.AppVersion | quote }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- end }}

{{- define "opsflow.labels" -}}
{{ include "opsflow.baseLabels" . }}
app.kubernetes.io/component: server
{{- end }}

{{- define "opsflow.testLabels" -}}
{{ include "opsflow.baseLabels" . }}
app.kubernetes.io/component: test
{{- end }}

{{- define "opsflow.instanceLabels" -}}
app.kubernetes.io/name: {{ include "opsflow.name" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
{{- end }}

{{- define "opsflow.selectorLabels" -}}
{{ include "opsflow.instanceLabels" . }}
app.kubernetes.io/component: server
{{- end }}

{{/* 内置 MySQL 的名称和标签 */}}
{{- define "opsflow.mysql.fullname" -}}
{{- printf "%s-mysql" (include "opsflow.fullname" .) | trunc 63 | trimSuffix "-" }}
{{- end }}

{{- define "opsflow.mysql.selectorLabels" -}}
{{ include "opsflow.instanceLabels" . }}
app.kubernetes.io/component: mysql
{{- end }}

{{- define "opsflow.mysql.labels" -}}
helm.sh/chart: {{ include "opsflow.chart" . }}
{{ include "opsflow.mysql.selectorLabels" . }}
app.kubernetes.io/version: {{ .Values.mysql.image.tag | quote }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- end }}

{{- define "opsflow.mysql.secretName" -}}
{{- default (include "opsflow.mysql.fullname" .) .Values.mysql.auth.existingSecret }}
{{- end }}

{{- define "opsflow.image" -}}
{{- printf "%s:%s" .Values.image.repository (default .Chart.AppVersion .Values.image.tag) }}
{{- end }}

{{- define "opsflow.serviceAccountName" -}}
{{- if .Values.serviceAccount.create }}
{{- default (include "opsflow.fullname" .) .Values.serviceAccount.name }}
{{- else }}
{{- default "default" .Values.serviceAccount.name }}
{{- end }}
{{- end }}

{{- define "opsflow.dataClaimName" -}}
{{- default (printf "%s-data" (include "opsflow.fullname" .)) .Values.persistence.existingClaim }}
{{- end }}

{{- define "opsflow.workspaceClaimName" -}}
{{- default (printf "%s-workspace" (include "opsflow.fullname" .)) .Values.workspace.persistence.existingClaim }}
{{- end }}

{{/*
必填项检查：缺少时直接拒绝渲染，避免装出一个起不来、或者凭据主密钥落在临时盘上的实例。
*/}}
{{- define "opsflow.validate" -}}
{{- if not .Values.secretKey.existingSecret }}
{{- fail "必须设置 secretKey.existingSecret：先建一个含凭据加密主密钥的 Secret，例如\n  kubectl create secret generic opsflow-secret-key --from-literal=secret-key=\"$(openssl rand -base64 32)\"\n然后 --set secretKey.existingSecret=opsflow-secret-key。主密钥丢失后已保存的凭据无法解密，务必备份。" }}
{{- end }}
{{- if not .Values.mysql.enabled }}
{{- if not (or .Values.database.external.url .Values.database.external.host) }}
{{- fail "必须设置 database.external.host（或 database.external.url）；只想体验可以用 --set mysql.enabled=true 启用内置测试库" }}
{{- end }}
{{- if not .Values.database.external.existingSecret }}
{{- fail "必须设置 database.external.existingSecret：含数据库口令的 Secret，例如\n  kubectl create secret generic opsflow-db --from-literal=db-password='<口令>'" }}
{{- end }}
{{- end }}
{{- end }}

{{/* 数据库连接串 */}}
{{- define "opsflow.dbUrl" -}}
{{- if .Values.mysql.enabled }}
{{- printf "jdbc:mysql://%s:3306/%s?%s&serverTimezone=%s" (include "opsflow.mysql.fullname" .) .Values.mysql.database .Values.database.external.params .Values.timezone }}
{{- else if .Values.database.external.url }}
{{- .Values.database.external.url }}
{{- else }}
{{- printf "jdbc:mysql://%s:%v/%s?%s&serverTimezone=%s" .Values.database.external.host .Values.database.external.port .Values.database.external.name .Values.database.external.params .Values.timezone }}
{{- end }}
{{- end }}
