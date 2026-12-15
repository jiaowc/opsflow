package com.opsflow.integration.pipeline;

import com.opsflow.api.dto.TemplateVariableCheckDTO;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 步骤里各类「命令」字段执行时平台会替换的 ${变量}，供 {@link PipelineTemplateVariableChecker} 检查命令写法。
 * <p>
 * 清单以执行器实际替换的为准，执行器改了替换逻辑时这里一起改：
 * </p>
 * <ul>
 *   <li>构建命令（build.buildCommand）：BuildStepExecutor#renderBuildCommand，变量表是
 *       {@link PipelineTemplateRenderer#buildVariables}，和 K8s 模版同一套；</li>
 *   <li>docker build 命令（docker_build.dockerBuildCommand）：DockerBuildStepExecutor#resolveDockerBuildCommand，
 *       只替换它自己算出的 registry、tag、镜像地址、路径等；</li>
 *   <li>docker push 命令（push_image.dockerPushCommand）：PushImageStepExecutor#resolveDockerPushCommand，
 *       只替换 ${image} / ${imageFullName}；</li>
 *   <li>额外部署脚本（deploy.deployScript）、清理命令（clean.cleanCommand）：原样执行，不替换任何平台变量。</li>
 * </ul>
 * <p>命令最终交给构建 / 部署节点的 shell 执行，平台不替换的 ${X}、$X、$(cmd) 都由 shell 处理。</p>
 */
public final class StepCommandVariables {

    public static final String TYPE_BUILD_COMMAND = "build-command";
    public static final String TYPE_DOCKER_BUILD_COMMAND = "docker-build-command";
    public static final String TYPE_DOCKER_PUSH_COMMAND = "docker-push-command";
    public static final String TYPE_DEPLOY_SCRIPT = "deploy-script";
    public static final String TYPE_CLEAN_COMMAND = "clean-command";

    /** 步骤内容字段 → 检查类型，顺序即说明里列出的顺序 */
    private static final Map<String, String> TYPES_BY_FIELD;
    /** 检查类型 → 在提示里的叫法 */
    private static final Map<String, String> LABELS;
    private static final String TEMPLATE_LABEL = "「Dockerfile / K8s 模版」";

    static {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("buildCommand", TYPE_BUILD_COMMAND);
        fields.put("dockerBuildCommand", TYPE_DOCKER_BUILD_COMMAND);
        fields.put("dockerPushCommand", TYPE_DOCKER_PUSH_COMMAND);
        fields.put("deployScript", TYPE_DEPLOY_SCRIPT);
        fields.put("cleanCommand", TYPE_CLEAN_COMMAND);
        TYPES_BY_FIELD = Collections.unmodifiableMap(fields);

        Map<String, String> labels = new LinkedHashMap<>();
        labels.put(TYPE_BUILD_COMMAND, "「构建命令」");
        labels.put(TYPE_DOCKER_BUILD_COMMAND, "「docker build 命令」");
        labels.put(TYPE_DOCKER_PUSH_COMMAND, "「docker push 命令」");
        labels.put(TYPE_DEPLOY_SCRIPT, "「额外部署脚本」");
        labels.put(TYPE_CLEAN_COMMAND, "「清理命令」");
        LABELS = Collections.unmodifiableMap(labels);
    }

    private StepCommandVariables() {
    }

    public static boolean isCommandType(String type) {
        return type != null && LABELS.containsKey(type);
    }

    /** 步骤内容字段名 → 检查类型（buildCommand → build-command 等） */
    public static Map<String, String> typesByField() {
        return TYPES_BY_FIELD;
    }

    /**
     * 某类命令执行时平台会替换的变量，顺序即展示顺序；不替换任何变量的命令返回空列表。
     */
    public static List<TemplateVariableCheckDTO.Variable> supportedVariables(String type) {
        if (TYPE_BUILD_COMMAND.equals(type)) {
            return buildCommandVariables();
        }
        if (TYPE_DOCKER_BUILD_COMMAND.equals(type)) {
            return dockerBuildCommandVariables();
        }
        if (TYPE_DOCKER_PUSH_COMMAND.equals(type)) {
            List<TemplateVariableCheckDTO.Variable> list = new ArrayList<>();
            String condition = "来自前面的镜像制作步骤";
            PipelineTemplateVariableChecker.add(list, "imageFullName", "要推送的完整镜像地址（已加引号）", condition);
            PipelineTemplateVariableChecker.add(list, "image", "同 imageFullName", condition);
            return list;
        }
        return new ArrayList<>();
    }

    /** 构建命令和 K8s 模版用同一张变量表，只是取值直接拼进 shell 命令 */
    private static List<TemplateVariableCheckDTO.Variable> buildCommandVariables() {
        List<TemplateVariableCheckDTO.Variable> list =
                PipelineTemplateVariableChecker.supportedVariables(PipelineTemplateVariableChecker.TYPE_DEPLOYMENT);
        for (TemplateVariableCheckDTO.Variable variable : list) {
            if ("service".equals(variable.getName())) {
                variable.setCondition("取值直接拼进命令，名称含中文、空格等字符时构建会失败，建议用 serviceName");
            } else if ("image".equals(variable.getName())) {
                variable.setDescription("前面步骤产出的完整镜像地址");
            }
        }
        return list;
    }

    private static List<TemplateVariableCheckDTO.Variable> dockerBuildCommandVariables() {
        List<TemplateVariableCheckDTO.Variable> list = new ArrayList<>();
        PipelineTemplateVariableChecker.add(list, "registry", "镜像仓库地址（默认镜像仓库）", null);
        PipelineTemplateVariableChecker.add(list, "harbor", "同 registry，兼容旧命令", null);
        PipelineTemplateVariableChecker.add(list, "namespace",
                "镜像命名空间（镜像路径里的命名空间）：步骤参数 imageNamespace → 环境的「镜像命名空间」→ K8s 命名空间 → 环境名称", null);
        PipelineTemplateVariableChecker.add(list, "imageNamespace", "同 namespace", null);
        PipelineTemplateVariableChecker.add(list, "k8sNamespace", "K8s 命名空间（没配时为环境名称）", null);
        PipelineTemplateVariableChecker.add(list, "serviceName", "服务标识（服务的 code）", null);
        PipelineTemplateVariableChecker.add(list, "serviceCode", "同 serviceName", null);
        PipelineTemplateVariableChecker.add(list, "tag", "本次镜像 tag：步骤参数 tag / tagFormat，默认构建时间 yyyyMMddHHmmss", null);
        PipelineTemplateVariableChecker.add(list, "imageTag", "同 tag", null);
        PipelineTemplateVariableChecker.add(list, "image", "本次构建的完整镜像地址：registry/namespace/serviceName:tag", null);
        PipelineTemplateVariableChecker.add(list, "imageFullName", "同 image", null);
        PipelineTemplateVariableChecker.add(list, "dockerfilePath", "工作目录下 Dockerfile 的完整路径（已加引号）", null);
        PipelineTemplateVariableChecker.add(list, "workspace", "工作目录（已加引号）", null);
        return list;
    }

    /**
     * 变量在别的命令或模版里能用、在这个命令里不会被替换时，返回能用的地方（如「「构建命令」、「Dockerfile / K8s 模版」」）；
     * 哪里都不是平台变量时返回 null。
     */
    static String availableElsewhere(String type, String name) {
        List<String> places = new ArrayList<>();
        for (String other : LABELS.keySet()) {
            if (!other.equals(type) && contains(supportedVariables(other), name)) {
                places.add(LABELS.get(other));
            }
        }
        for (String template : Arrays.asList(PipelineTemplateVariableChecker.TYPE_DOCKERFILE,
                PipelineTemplateVariableChecker.TYPE_DEPLOYMENT, PipelineTemplateVariableChecker.TYPE_SERVICE)) {
            if (contains(PipelineTemplateVariableChecker.supportedVariables(template), name)) {
                places.add(TEMPLATE_LABEL);
                break;
            }
        }
        return places.isEmpty() ? null : String.join("、", places);
    }

    private static boolean contains(List<TemplateVariableCheckDTO.Variable> variables, String name) {
        for (TemplateVariableCheckDTO.Variable variable : variables) {
            if (variable.getName().equals(name)) {
                return true;
            }
        }
        return false;
    }
}
