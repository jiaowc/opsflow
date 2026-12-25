package com.opsflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.api.dto.PipelineJobViewDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.mapper.ServiceMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.Env;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.integration.k8s.K8sCredentialService;
import com.opsflow.integration.pipeline.DeployTarget;
import com.opsflow.integration.pipeline.DirectKubectlRunner;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.service.PipelineRunService;
import com.opsflow.service.WorkloadInstanceService;
import com.opsflow.service.impl.pipeline.DeployTargetResolver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;

@Slf4j
@Service
public class WorkloadInstanceServiceImpl implements WorkloadInstanceService {

    private static final int COMMAND_TIMEOUT_MS = 30000;
    private static final int DEFAULT_TAIL_LINES = 300;
    private static final int MAX_TAIL_LINES = 2000;
    private static final int MAX_LOG_CHARS = 1024 * 1024;
    private static final String SPLIT = "__OPSFLOW_SPLIT__";
    private static final String NOT_OWNED = "__OPSFLOW_NOT_OWNED__";
    private static final String NOT_OWNED_MESSAGE = "Pod 不属于当前服务";
    private static final Pattern K8S_NAME = Pattern.compile("[a-z0-9]([-a-z0-9.]*[a-z0-9])?");

    @Autowired
    private PipelineRunService pipelineRunService;

    @Autowired
    private ServiceMapper serviceMapper;

    @Autowired
    private EnvMapper envMapper;

    @Autowired
    private PipelineMapper pipelineMapper;

    @Autowired
    private BuildJobMapper buildJobMapper;

    @Autowired
    private K8sCredentialService k8sCredentialService;

    @Autowired
    private NodeCommandHelper nodeCommandHelper;

    @Autowired
    private DirectKubectlRunner directKubectlRunner;

    @Autowired
    private DeployTargetResolver deployTargetResolver;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private static final class Target {
        String namespace;
        String deployment;
        Long clusterId;
        DeployTarget deployTarget;
        String pipelineName;
        String envName;
    }

    @Override
    public Map<String, Object> listInstances(Long jobId) {
        Target t = resolveTarget(jobId);
        String ns = NodeCommandHelper.shellQuote(t.namespace);
        String deploy = NodeCommandHelper.shellQuote("deployment/" + t.deployment);
        String script = "D=$(kubectl -n " + ns + " get " + deploy + " -o json --request-timeout=15s 2>&1) || { " + print("D") + "; exit 1; }\n"
                + selectorScript(t)
                + "P=$(kubectl -n " + ns + " get pods -l \"${SEL%,}\" -o json --request-timeout=15s 2>&1) || { " + print("P") + "; exit 1; }\n"
                + print("D") + "; echo '" + SPLIT + "'; " + print("P") + "\n";
        String output = runKubectl(t, script, "instances");

        int idx = output.indexOf(SPLIT);
        if (idx < 0) {
            throw new BusinessException("解析集群返回失败");
        }
        JsonNode deployment = readJson(output.substring(0, idx));
        JsonNode pods = readJson(output.substring(idx + SPLIT.length()));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("namespace", t.namespace);
        result.put("deployment", t.deployment);
        result.put("envName", t.envName);
        result.put("summary", deploymentSummary(deployment));
        List<Map<String, Object>> podList = new ArrayList<>();
        for (JsonNode pod : pods.path("items")) {
            podList.add(podView(pod));
        }
        podList.sort(Comparator.comparing(p -> String.valueOf(p.get("name"))));
        result.put("pods", podList);
        return result;
    }

    @Override
    public String podLogs(Long jobId, String podName, String container, Integer tailLines, boolean previous) {
        Target t = resolveTarget(jobId);
        assertOwnPod(t, podName);
        int tail = tailLines == null || tailLines <= 0 ? DEFAULT_TAIL_LINES : Math.min(tailLines, MAX_TAIL_LINES);
        StringBuilder cmd = new StringBuilder(ownerCheckScript(t, podName)).append("kubectl -n ").append(NodeCommandHelper.shellQuote(t.namespace))
                .append(" logs ").append(NodeCommandHelper.shellQuote(podName))
                .append(" --tail=").append(tail).append(" --timestamps --request-timeout=20s");
        if (container != null && !container.trim().isEmpty()) {
            if (!K8S_NAME.matcher(container.trim()).matches()) {
                throw new BusinessException("容器名称不合法");
            }
            cmd.append(" -c ").append(NodeCommandHelper.shellQuote(container.trim()));
        }
        if (previous) {
            cmd.append(" --previous");
        }
        String output = runKubectl(t, cmd.append(" 2>&1\n").toString(), "logs");
        if (output.length() > MAX_LOG_CHARS) {
            output = "...（仅显示最后 1MB）\n" + output.substring(output.length() - MAX_LOG_CHARS);
        }
        return output;
    }

    @Override
    public List<Map<String, Object>> podEvents(Long jobId, String podName) {
        Target t = resolveTarget(jobId);
        assertOwnPod(t, podName);
        String script = ownerCheckScript(t, podName) + "kubectl -n " + NodeCommandHelper.shellQuote(t.namespace)
                + " get events --field-selector " + NodeCommandHelper.shellQuote("involvedObject.name=" + podName)
                + " -o json --request-timeout=15s 2>&1\n";
        JsonNode events = readJson(runKubectl(t, script, "events"));
        List<Map<String, Object>> list = new ArrayList<>();
        for (JsonNode e : events.path("items")) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", e.path("type").asText(""));
            item.put("reason", e.path("reason").asText(""));
            item.put("message", e.path("message").asText(""));
            item.put("count", e.path("count").asInt(1));
            item.put("time", firstText(e, "lastTimestamp", "eventTime", "firstTimestamp"));
            list.add(item);
        }
        list.sort((a, b) -> String.valueOf(b.get("time")).compareTo(String.valueOf(a.get("time"))));
        return list;
    }

    private Target resolveTarget(Long jobId) {
        // getPipelineJob 内部已做环境/视图权限校验
        PipelineJobViewDTO job = pipelineRunService.getPipelineJob(jobId);
        com.opsflow.dao.model.Service service = job.getServiceId() != null ? serviceMapper.selectById(job.getServiceId()) : null;
        Env env = job.getEnvId() != null ? envMapper.selectById(job.getEnvId()) : null;
        if (service == null || env == null) {
            throw new BusinessException("任务未关联服务或环境");
        }
        BuildJob latest = job.getLatestBuildId() != null ? buildJobMapper.selectOne(new LambdaQueryWrapper<BuildJob>()
                .select(BuildJob::getPipelineTemplateId, BuildJob::getBuildParameters)
                .eq(BuildJob::getId, job.getLatestBuildId())) : null;
        JsonNode params = parseParams(latest != null ? latest.getBuildParameters() : null);

        // 与部署步骤（PipelineRunServiceImpl#buildContext）保持一致的取值规则
        Target t = new Target();
        t.deployment = !isBlank(service.getK8sDeployment()) ? service.getK8sDeployment().trim() : service.getCode();
        t.namespace = !isBlank(params.path("k8sNamespace").asText(null))
                ? params.path("k8sNamespace").asText().trim() : env.getK8sNamespace();
        String buildParameters = latest != null ? latest.getBuildParameters() : null;
        t.clusterId = deployTargetResolver.effectiveClusterId(env, buildParameters);
        if (isBlank(t.deployment)) {
            throw new BusinessException("服务未配置 K8s Deployment 名称");
        }
        if (isBlank(t.namespace)) {
            throw new BusinessException("环境未配置 K8s 命名空间");
        }
        t.namespace = t.namespace.trim();
        t.envName = env.getName();
        Long templateId = latest != null && latest.getPipelineTemplateId() != null
                ? latest.getPipelineTemplateId() : job.getPipelineTemplateId();
        Pipeline pipeline = templateId != null ? pipelineMapper.selectById(templateId) : null;
        t.pipelineName = pipeline != null ? pipeline.getName() : null;
        t.deployTarget = deployTargetResolver.resolveForDeployStep(env, buildParameters, pipeline);
        return t;
    }

    private JsonNode parseParams(String json) {
        if (isBlank(json)) {
            return objectMapper.createObjectNode();
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            return node != null && node.isObject() ? node : objectMapper.createObjectNode();
        } catch (Exception e) {
            return objectMapper.createObjectNode();
        }
    }

    /**
     * 只允许查看本服务 Deployment 创建的 Pod：这里只做名称的前置过滤（{deployment}-{rs hash}-{pod hash}），
     * 明显不对的名称不用连集群；真正的归属由 {@link #ownerCheckScript} 按 Deployment 的选择器在集群里判断，
     * 因为同命名空间里别的服务的 Pod 名也可能以「本服务名-」开头（如 api 与 api-admin）。
     */
    private void assertOwnPod(Target t, String podName) {
        if (podName == null || !K8S_NAME.matcher(podName).matches() || !podName.startsWith(t.deployment + "-")) {
            throw new BusinessException(NOT_OWNED_MESSAGE);
        }
    }

    /** 原样输出 shell 变量。不能用 echo：官方镜像的 sh 是 dash，它的 echo 会把 JSON 里的 \n 变成真换行 */
    private static String print(String variable) {
        return "printf '%s\\n' \"$" + variable + "\"";
    }

    /** 读取本服务 Deployment 的 matchLabels，写入 shell 变量 SEL（形如 a=1,b=2,） */
    private static String selectorScript(Target t) {
        String ns = NodeCommandHelper.shellQuote(t.namespace);
        String deploy = NodeCommandHelper.shellQuote("deployment/" + t.deployment);
        String selectorTpl = NodeCommandHelper.shellQuote(
                "{{range $k, $v := .spec.selector.matchLabels}}{{$k}}={{$v}},{{end}}");
        return "SEL=$(kubectl -n " + ns + " get " + deploy + " -o go-template=" + selectorTpl
                + " --request-timeout=15s 2>&1) || { " + print("SEL") + "; exit 1; }\n";
    }

    /**
     * 在同一次远程调用里先确认 Pod 由本服务 Deployment 的选择器选中，不是则输出 {@link #NOT_OWNED} 并退出。
     * 选择器为空时 {@code -l ""} 会匹配全部 Pod，所以直接判定不属于；查询结果不是 {@code pod/<名称>} 时也判定不属于。
     */
    private static String ownerCheckScript(Target t, String podName) {
        String ns = NodeCommandHelper.shellQuote(t.namespace);
        return selectorScript(t)
                + "[ -n \"${SEL%,}\" ] || { echo " + NOT_OWNED + "; exit 3; }\n"
                + "OWN=$(kubectl -n " + ns + " get pods -l \"${SEL%,}\" --field-selector "
                + NodeCommandHelper.shellQuote("metadata.name=" + podName)
                + " -o name --request-timeout=15s 2>&1) || { " + print("OWN") + "; exit 1; }\n"
                // 查不到时 kubectl 退出码为 0，并把「No resources found」写到 stderr（已并入 OWN），所以按 pod/ 前缀判断
                + "case \"$OWN\" in pod/*) ;; *) echo " + NOT_OWNED + "; exit 3;; esac\n";
    }

    private String runKubectl(Target t, String script, String purpose) {
        String sessionKey = "instance-" + purpose + "-" + UUID.randomUUID().toString().substring(0, 8);
        NodeCommandHelper.CommandResult result = execute(t, script, sessionKey);
        String output = result.getOutput() != null ? result.getOutput().trim() : "";
        if (output.startsWith(NOT_OWNED)) {
            throw new BusinessException(NOT_OWNED_MESSAGE);
        }
        if (!result.isSuccess()) {
            String message = output.isEmpty() || result.isClusterUnreachable() ? result.getErrorMessage() : output;
            if (message != null && message.length() > 500) {
                message = message.substring(0, 500) + "...";
            }
            throw new BusinessException("查询集群失败: " + (message != null ? message : "命令执行失败"));
        }
        return output;
    }

    private NodeCommandHelper.CommandResult execute(Target t, String script, String sessionKey) {
        DeployTarget target = t.deployTarget;
        if (target.isNone() && target.isClusterManaged()) {
            throw new BusinessException(NodeCommandHelper.missingDeployTargetMessage(t.pipelineName, target));
        }
        // 集群设置了连接方式时只用它自己的 kubeconfig；没设置的保持原来的取值
        String kubeconfig = target.isClusterManaged()
                ? k8sCredentialService.requireClusterKubeconfig(target.getClusterId(), target.getClusterName())
                : k8sCredentialService.resolveKubeconfigContent(t.clusterId, null);
        if (isBlank(kubeconfig)) {
            throw new BusinessException("环境所属集群未关联有效的 Kubeconfig");
        }
        if (target.getNodeId() == null) {
            // 直连，或没设置连接方式、流水线也没选部署节点（一直是在 OpsFlow 本机查询）
            return directKubectlRunner.run(kubeconfig, target.getClusterName(), script, COMMAND_TIMEOUT_MS);
        }
        // buildRemoteKubeconfigSetup 已自带 umask 077 与 trap 清理
        return nodeCommandHelper.runOnNode(target.getNodeId(),
                k8sCredentialService.buildRemoteKubeconfigSetup(sessionKey, t.clusterId, null) + script, COMMAND_TIMEOUT_MS);
    }

    private JsonNode readJson(String text) {
        try {
            return objectMapper.readTree(text.trim());
        } catch (Exception e) {
            String preview = text.length() > 300 ? text.substring(0, 300) + "..." : text;
            throw new BusinessException("解析集群返回失败: " + preview.trim());
        }
    }

    private Map<String, Object> deploymentSummary(JsonNode d) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("replicas", d.path("spec").path("replicas").asInt(0));
        s.put("readyReplicas", d.path("status").path("readyReplicas").asInt(0));
        s.put("updatedReplicas", d.path("status").path("updatedReplicas").asInt(0));
        s.put("availableReplicas", d.path("status").path("availableReplicas").asInt(0));
        List<String> images = new ArrayList<>();
        for (JsonNode c : d.path("spec").path("template").path("spec").path("containers")) {
            images.add(c.path("image").asText(""));
        }
        s.put("images", images);
        return s;
    }

    private Map<String, Object> podView(JsonNode pod) {
        Map<String, Object> p = new LinkedHashMap<>();
        JsonNode status = pod.path("status");
        p.put("name", pod.path("metadata").path("name").asText(""));
        p.put("node", pod.path("spec").path("nodeName").asText(""));
        p.put("podIp", status.path("podIP").asText(""));
        p.put("startTime", status.path("startTime").asText(""));

        int ready = 0;
        int total = 0;
        int restarts = 0;
        String waitingReason = null;
        String lastTermination = null;
        List<String> containers = new ArrayList<>();
        for (JsonNode c : pod.path("spec").path("containers")) {
            containers.add(c.path("name").asText(""));
        }
        for (JsonNode cs : status.path("containerStatuses")) {
            total++;
            if (cs.path("ready").asBoolean(false)) {
                ready++;
            }
            restarts += cs.path("restartCount").asInt(0);
            String reason = cs.path("state").path("waiting").path("reason").asText(null);
            if (reason == null) {
                reason = cs.path("state").path("terminated").path("reason").asText(null);
            }
            if (reason != null && waitingReason == null) {
                waitingReason = reason;
            }
            JsonNode last = cs.path("lastState").path("terminated");
            if (!last.isMissingNode() && lastTermination == null) {
                lastTermination = last.path("reason").asText("") + " (exit " + last.path("exitCode").asInt() + ", "
                        + last.path("finishedAt").asText("") + ")";
            }
        }
        if (total == 0) {
            total = containers.size();
        }
        String display = pod.path("metadata").has("deletionTimestamp") ? "Terminating"
                : waitingReason != null ? waitingReason : status.path("phase").asText("Unknown");
        p.put("status", display);
        p.put("ready", ready + "/" + total);
        p.put("allReady", total > 0 && ready == total);
        p.put("restarts", restarts);
        p.put("lastTermination", lastTermination);
        p.put("containers", containers);
        return p;
    }

    private static String firstText(JsonNode node, String... fields) {
        for (String f : fields) {
            String v = node.path(f).asText(null);
            if (v != null && !v.isEmpty() && !"null".equals(v)) {
                return v;
            }
        }
        return "";
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
