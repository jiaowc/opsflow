package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.integration.registry.ImageRegistryService;
import com.opsflow.integration.registry.RegistryAddress;
import com.opsflow.integration.pipeline.ImageNamespace;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import com.opsflow.integration.pipeline.StageLogHelper;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.integration.pipeline.PipelineNodeKind;
import com.opsflow.integration.pipeline.PipelineTemplateRenderer;
import com.opsflow.integration.pipeline.WorkspacePathHelper;
import com.opsflow.integration.pipeline.step.StepExecutor;
import com.opsflow.integration.pipeline.step.StepExecutionResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Docker 镜像制作：1) 写入 Dockerfile  2) docker build
 * 默认命令：docker build -f ${dockerfilePath} -t ${harbor}/${namespace}/${serviceName}:${tag} ${workspace}
 * tag 为当前时间戳（yyyyMMddHHmmss）。
 * <p>镜像路径里的 ${namespace} 是镜像命名空间：步骤参数 imageNamespace → 环境的「镜像命名空间」→ K8s 命名空间
 * → 环境名称 → default（见 {@link ImageNamespace}）。步骤输出的 namespace 是 K8s 命名空间（后面的回滚步骤据此
 * kubectl -n），镜像命名空间另外输出 imageNamespace；不配镜像命名空间时两者相同，与以前一致。</p>
 */
@Slf4j
@Component
public class DockerBuildStepExecutor implements StepExecutor {

    public static final String DEFAULT_DOCKER_BUILD_COMMAND =
            "docker build -f ${dockerfilePath} -t ${harbor}/${namespace}/${serviceName}:${tag} ${workspace}";

    @Autowired
    private NodeCommandHelper nodeCommandHelper;

    @Autowired
    private ImageRegistryService imageRegistryService;

    @Override
    public StepExecutionResult execute(String stepType, Map<String, String> stepParams, PipelineExecutionContext context) {
        StepExecutionResult result = new StepExecutionResult();
        result.setSuccess(false);
        result.setOutputData(new HashMap<>());

        try {
            String workspace = context.getWorkspace();
            String nodeDesc = nodeCommandHelper.describeBuildNode(context);
            StringBuilder logBuilder = new StringBuilder();
            logBuilder.append("执行节点: ").append(nodeDesc).append('\n')
                    .append("工作目录: ").append(workspace).append('\n');
            context.emitLog(logBuilder.toString());

            String harbor = resolveHarbor(context);
            if (harbor == null || harbor.isEmpty()) {
                result.setErrorMessage("镜像仓库地址未配置，请在「凭据与集成 → 组件」中添加镜像仓库组件（Harbor 或 Docker Registry）");
                return result;
            }
            String namespace;
            try {
                namespace = resolveImageNamespace(stepParams, context);
            } catch (IllegalArgumentException e) {
                result.setErrorMessage(e.getMessage());
                return result;
            }
            String k8sNamespace = resolveNamespace(context);
            String serviceName = context.getService().getCode();
            String tag = buildImageTag(stepParams);
            String imageFullName = harbor + "/" + namespace + "/" + serviceName + ":" + tag;

            String dockerfilePath = stepParams.getOrDefault("dockerfilePath", context.getService().getDockerfilePath());
            if (dockerfilePath == null || dockerfilePath.trim().isEmpty()) {
                dockerfilePath = "Dockerfile";
            }
            String dockerfileShell = WorkspacePathHelper.toRemoteShellPath(workspace + "/" + dockerfilePath);
            String workspaceShell = WorkspacePathHelper.toRemoteShellPath(workspace);

            Map<String, String> buildVars = new HashMap<>();
            buildVars.put("harbor", harbor);
            // ${registry} 与 ${harbor} 同值；${harbor} 保留兼容旧模版
            buildVars.put("registry", harbor);
            buildVars.put("namespace", namespace);
            buildVars.put("imageNamespace", namespace);
            buildVars.put("k8sNamespace", k8sNamespace);
            buildVars.put("serviceName", serviceName);
            buildVars.put("serviceCode", serviceName);
            buildVars.put("tag", tag);
            buildVars.put("imageTag", tag);
            buildVars.put("image", imageFullName);
            buildVars.put("imageFullName", imageFullName);
            buildVars.put("dockerfilePath", dockerfileShell);
            buildVars.put("workspace", workspaceShell);

            // ---- 1) 写入 Dockerfile（模版内容）----
            String dockerfileContent = stepParams.get("dockerfileContent");
            if (dockerfileContent != null && !dockerfileContent.trim().isEmpty()) {
                Map<String, String> renderParams = new HashMap<>(stepParams);
                renderParams.putAll(buildVars);
                dockerfileContent = PipelineTemplateRenderer.render(dockerfileContent, context, renderParams);
                String writeCmd = NodeCommandHelper.heredoc("cat > " + dockerfileShell, dockerfileContent) + "\n"
                        + "echo \"Dockerfile 已写入: " + dockerfileShell + "\"\n"
                        + "ls -la " + dockerfileShell;
                StageLogHelper.append(logBuilder, context, "\n======== [1/2] 写入 Dockerfile ========\n");
                log.info("写入 Dockerfile: {}", dockerfileShell);
                NodeCommandHelper.CommandResult writeResult =
                        nodeCommandHelper.runOnBuildNode(context, writeCmd, workspace);
                StageLogHelper.appendCommandOutput(logBuilder, context, writeResult.getOutput());
                if (!writeResult.isSuccess()) {
                    result.setLog(StageLogHelper.finalLog(context, logBuilder));
                    result.setErrorMessage(writeResult.getErrorMessage() != null
                            ? writeResult.getErrorMessage()
                            : "写入 Dockerfile 失败，退出码: " + writeResult.getExitCode());
                    return result;
                }
            } else {
                StageLogHelper.append(logBuilder, context, "\n======== [1/2] 写入 Dockerfile ========\n"
                        + "未配置模版内容，使用工作目录已有文件: " + dockerfilePath + "\n");
            }

            // ---- 2) docker build ----
            String dockerBuildCommand = resolveDockerBuildCommand(stepParams, buildVars);
            StageLogHelper.append(logBuilder, context,
                    "\n======== [2/2] docker build ========\n$ " + dockerBuildCommand + "\n");
            log.info("执行 docker build: {}", dockerBuildCommand);

            NodeCommandHelper.CommandResult buildResult =
                    nodeCommandHelper.runOnBuildNode(context, dockerBuildCommand, workspace);
            StageLogHelper.appendCommandOutput(logBuilder, context, buildResult.getOutput());
            if (!buildResult.isSuccess()) {
                result.setLog(StageLogHelper.finalLog(context, logBuilder));
                result.setErrorMessage(buildResult.getErrorMessage() != null
                        ? buildResult.getErrorMessage()
                        : "docker build 失败，退出码: " + buildResult.getExitCode());
                return result;
            }

            StageLogHelper.append(logBuilder, context, "\n-------- docker build 完成 --------\n"
                    + "镜像全名: " + imageFullName + "\n"
                    + "harbor: " + harbor + "\n"
                    + "imageNamespace: " + namespace + "\n"
                    + "serviceName: " + serviceName + "\n"
                    + "tag: " + tag + "\n"
                    + "Dockerfile: " + dockerfilePath + "\n");

            String inspectCmd = "docker images --format 'table {{.Repository}}:{{.Tag}}\\t{{.ID}}\\t{{.Size}}\\t{{.CreatedSince}}' "
                    + NodeCommandHelper.shellQuote(imageFullName)
                    + " 2>/dev/null || docker images | grep -F "
                    + NodeCommandHelper.shellQuote(serviceName + ":" + tag)
                    + " || true";
            // 输出只有几行，取回后加上标题再记录
            NodeCommandHelper.CommandResult inspectResult =
                    nodeCommandHelper.captureOnBuildNode(context, inspectCmd, workspace);
            if (inspectResult.getOutput() != null && !inspectResult.getOutput().trim().isEmpty()) {
                StageLogHelper.append(logBuilder, context, "本地镜像:\n" + inspectResult.getOutput().trim() + "\n");
            }

            result.getOutputData().put("imageTag", tag);
            result.getOutputData().put("tag", tag);
            result.getOutputData().put("imageFullName", imageFullName);
            result.getOutputData().put("image", imageFullName);
            result.getOutputData().put("dockerfilePath", dockerfilePath);
            result.getOutputData().put("harbor", harbor);
            result.getOutputData().put("harborRegistry", harbor);
            result.getOutputData().put("registry", harbor);
            result.getOutputData().put("imageNamespace", namespace);
            // 后面的回滚步骤读 namespace 做 kubectl -n，所以这里是 K8s 命名空间，不是镜像命名空间
            result.getOutputData().put("namespace", k8sNamespace);
            result.getOutputData().put("serviceName", serviceName);
            result.getOutputData().put("serviceCode", serviceName);

            boolean pushAfterBuild = Boolean.parseBoolean(stepParams.getOrDefault(
                    "pushAfterBuild",
                    String.valueOf("docker-build".equalsIgnoreCase(stepType))
            ));

            if (!pushAfterBuild) {
                result.setLog(StageLogHelper.finalLog(context, logBuilder));
                result.setSuccess(true);
                log.info("Docker 镜像构建成功: {}", imageFullName);
                return result;
            }

            StageLogHelper.append(logBuilder, context, "\n======== 推送镜像 ========\n");
            log.info("Docker 镜像构建成功，开始推送到镜像仓库: {}", imageFullName);
            String registry = RegistryAddress.extractRegistryFromImage(imageFullName);
            String loginPrefix = imageRegistryService.buildDockerLoginPrefix(registry, null);
            NodeCommandHelper.CommandResult pushResult = nodeCommandHelper.runOnBuildNode(
                    context,
                    loginPrefix + "docker push " + NodeCommandHelper.shellQuote(imageFullName),
                    workspace
            );
            StageLogHelper.appendCommandOutput(logBuilder, context, pushResult.getOutput());
            if (!pushResult.isSuccess()) {
                result.setLog(StageLogHelper.finalLog(context, logBuilder));
                result.setErrorMessage(pushResult.getErrorMessage() != null
                        ? pushResult.getErrorMessage()
                        : "Docker 镜像推送失败，退出码: " + pushResult.getExitCode());
                return result;
            }

            result.setLog(StageLogHelper.finalLog(context, logBuilder));
            result.setSuccess(true);
            log.info("Docker 镜像推送成功: {}", imageFullName);
        } catch (Exception e) {
            log.error("Docker 镜像构建或推送失败", e);
            result.setErrorMessage("Docker 镜像构建或推送失败: " + e.getMessage());
        }

        return result;
    }

    private String resolveHarbor(PipelineExecutionContext context) {
        String harborRegistry = null;
        if (context.getEnvironment() != null) {
            harborRegistry = context.getEnvironment().getHarborRegistry();
        }
        if (harborRegistry == null || harborRegistry.trim().isEmpty()) {
            harborRegistry = imageRegistryService.getRegistryHost(null);
        }
        return harborRegistry == null ? null : harborRegistry.trim();
    }

    /** 镜像命名空间：步骤参数 imageNamespace 优先，其次环境的配置，留空时同 {@link #resolveNamespace} */
    private String resolveImageNamespace(Map<String, String> stepParams, PipelineExecutionContext context) {
        String configured = ImageNamespace.normalize(stepParams.get("imageNamespace"));
        if (configured == null && context.getEnvironment() != null) {
            configured = context.getEnvironment().getImageNamespace();
        }
        return configured != null && !configured.trim().isEmpty() ? configured.trim() : resolveNamespace(context);
    }

    /**
     * K8s 命名空间（没配时用环境名称、再没有用 default）；也是没配镜像命名空间时镜像路径里的命名空间
     */
    private String resolveNamespace(PipelineExecutionContext context) {
        if (context.getEnvironment() == null) {
            return "default";
        }
        String ns = context.getEnvironment().getK8sNamespace();
        if (ns != null && !ns.trim().isEmpty()) {
            return ns.trim();
        }
        String envName = context.getEnvironment().getName();
        if (envName != null && !envName.trim().isEmpty()) {
            return envName.trim();
        }
        return "default";
    }

    /**
     * 默认：docker build -f ${dockerfilePath} -t ${harbor}/${namespace}/${serviceName}:${tag} ${workspace}
     */
    private String resolveDockerBuildCommand(Map<String, String> stepParams, Map<String, String> buildVars) {
        String custom = stepParams.get("dockerBuildCommand");
        String template = (custom != null && !custom.trim().isEmpty())
                ? custom.trim()
                : DEFAULT_DOCKER_BUILD_COMMAND;

        String extraArgs = stepParams.get("dockerBuildArgs");
        if (extraArgs != null && !extraArgs.trim().isEmpty()
                && (custom == null || custom.trim().isEmpty())) {
            // 仅在使用默认命令时插入额外参数
            template = "docker build " + extraArgs.trim()
                    + " -f ${dockerfilePath} -t ${harbor}/${namespace}/${serviceName}:${tag} ${workspace}";
        }

        String cmd = template;
        for (Map.Entry<String, String> entry : buildVars.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            cmd = cmd.replace("${" + entry.getKey() + "}", entry.getValue());
        }
        // -t 镜像名加引号，避免特殊字符
        if (cmd.contains(" -t ") && !cmd.contains(" -t '") && !cmd.contains(" -t \"")) {
            String image = buildVars.get("imageFullName");
            if (image != null) {
                cmd = cmd.replace(" -t " + image, " -t " + NodeCommandHelper.shellQuote(image));
            }
        }
        return cmd;
    }

    /** tag 默认当前时间戳 yyyyMMddHHmmss */
    private String buildImageTag(Map<String, String> stepParams) {
        String customTag = stepParams.get("tag");
        if (customTag != null && !customTag.trim().isEmpty()) {
            return sanitizeImageTag(customTag.trim());
        }
        String tagFormat = stepParams.get("tagFormat");
        String timestamp = new SimpleDateFormat("yyyyMMddHHmmss").format(new Date());
        if (tagFormat != null && !tagFormat.trim().isEmpty()) {
            return sanitizeImageTag(String.format(tagFormat, timestamp));
        }
        return timestamp;
    }

    /**
     * Docker tag 只允许 [A-Za-z0-9_.-]，不能以 . 或 - 开头，最长 128 字符。
     * 如自定义 tag 含分支名 feature/login 会变成 feature-login；超长时保留末尾（通常是时间戳）。
     */
    static String sanitizeImageTag(String raw) {
        String tag = raw.replaceAll("[^A-Za-z0-9_.-]", "-")
            .replaceAll("-{2,}", "-")
            .replaceAll("^[.-]+", "")
            .replaceAll("[.-]+$", "");
        if (tag.length() > 128) {
            tag = tag.substring(tag.length() - 128).replaceAll("^[.-]+", "");
        }
        return tag.isEmpty() ? new SimpleDateFormat("yyyyMMddHHmmss").format(new Date()) : tag;
    }

    @Override
    public Set<PipelineNodeKind> requiredNodeKinds() {
        return EnumSet.of(PipelineNodeKind.BUILD);
    }

    @Override
    public boolean supports(String stepType) {
        return "docker-build".equalsIgnoreCase(stepType)
                || "dockerbuild".equalsIgnoreCase(stepType)
                || "docker_build".equalsIgnoreCase(stepType);
    }
}
