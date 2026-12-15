package com.opsflow.integration.pipeline;

import com.opsflow.api.dto.TemplateVariableCheckDTO;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.Tag;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 模版保存前的结构检查（硬错误）：内容写错了，部署时一定失败，所以保存时直接拦下。
 * <ul>
 *   <li>Deployment / Service：先把平台变量换成示例值（变量表由 {@link PipelineTemplateRenderer} 生成，
 *       和真正部署时的渲染一致），再解析 YAML；检查 apiVersion、kind、metadata.name，
 *       kind 要和模版类型一致。</li>
 *   <li>Dockerfile：去掉注释、空行和 ARG 后，第一条指令必须是 FROM，且 FROM 后面写了镜像。</li>
 * </ul>
 * <p>和 {@link PipelineTemplateVariableChecker} 分开：那边查 ${变量} 写法，是软提示，可以确认后照样保存。</p>
 */
public final class PipelineTemplateStructureChecker {

    private static final Map<String, String> EXPECTED_KIND = new HashMap<>();

    static {
        EXPECTED_KIND.put(PipelineTemplateVariableChecker.TYPE_DEPLOYMENT, "Deployment");
        EXPECTED_KIND.put(PipelineTemplateVariableChecker.TYPE_SERVICE, "Service");
    }

    /**
     * 步骤参数里的模版正文键 → 模版类型。步骤定义的 contentConfig、流水线模版步骤覆盖的 parameters 都用这几个键。
     */
    public static final Map<String, String> CONTENT_KEY_TYPES;

    static {
        Map<String, String> keys = new LinkedHashMap<>();
        keys.put("dockerfileContent", PipelineTemplateVariableChecker.TYPE_DOCKERFILE);
        keys.put("deploymentTemplateContent", PipelineTemplateVariableChecker.TYPE_DEPLOYMENT);
        keys.put("serviceTemplateContent", PipelineTemplateVariableChecker.TYPE_SERVICE);
        CONTENT_KEY_TYPES = Collections.unmodifiableMap(keys);
    }

    private PipelineTemplateStructureChecker() {
    }

    /**
     * 检查模版内容的结构。
     *
     * @param type    dockerfile / deployment / service
     * @param content 模版内容；为空时不检查（是否必填由调用方决定）
     * @return 结构错误，没有时为空列表
     */
    public static List<TemplateVariableCheckDTO.StructureError> check(String type, String content) {
        if (content == null || content.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String normalizedType = normalizeType(type);
        if (PipelineTemplateVariableChecker.TYPE_DOCKERFILE.equals(normalizedType)) {
            return checkDockerfile(content);
        }
        String expectedKind = EXPECTED_KIND.get(normalizedType);
        if (expectedKind == null) {
            return Collections.emptyList();
        }
        return checkManifest(normalizedType, expectedKind, content);
    }

    /**
     * 保存接口拒绝时的原因：取第一处错误，多处时注明共几处。
     *
     * @param type   模版类型
     * @param errors {@link #check} 的结果，不能为空
     */
    public static String describe(String type, List<TemplateVariableCheckDTO.StructureError> errors) {
        TemplateVariableCheckDTO.StructureError first = errors.get(0);
        StringBuilder message = new StringBuilder(typeLabel(type)).append(" 模版内容有误：");
        if (first.getLine() != null) {
            message.append("第 ").append(first.getLine()).append(" 行，");
        }
        message.append(first.getMessage());
        if (errors.size() > 1) {
            message.append("（共 ").append(errors.size()).append(" 处）");
        }
        return message.toString();
    }

    /**
     * 保存接口用：有结构错误时返回拒绝原因，没有时返回 null。
     */
    public static String rejectReason(String type, String content) {
        List<TemplateVariableCheckDTO.StructureError> errors = check(type, content);
        return errors.isEmpty() ? null : describe(type, errors);
    }

    /**
     * 检查步骤参数里的模版正文（见 {@link #CONTENT_KEY_TYPES}），返回第一处问题的拒绝原因；都没问题或没有正文时返回 null。
     */
    public static String rejectReasonForStepContent(Map<String, String> params) {
        if (params == null) {
            return null;
        }
        for (Map.Entry<String, String> entry : CONTENT_KEY_TYPES.entrySet()) {
            String reason = rejectReason(entry.getValue(), params.get(entry.getKey()));
            if (reason != null) {
                return reason;
            }
        }
        return null;
    }

    private static String typeLabel(String type) {
        String normalizedType = normalizeType(type);
        if (PipelineTemplateVariableChecker.TYPE_DOCKERFILE.equals(normalizedType)) {
            return "Dockerfile";
        }
        String kind = EXPECTED_KIND.get(normalizedType);
        return kind != null ? kind : normalizedType;
    }

    private static String normalizeType(String type) {
        return type == null ? "" : type.trim().toLowerCase(Locale.ROOT);
    }

    // ---------------------------------------------------------- Dockerfile

    private static final Pattern DOCKER_DIRECTIVE = Pattern.compile("^#\\s*([A-Za-z]+)\\s*=\\s*(\\S*)\\s*$");

    /**
     * 按 Docker 的规则找第一条指令：注释行（# 开头）和空行跳过；指令行尾是转义符（默认 \，
     * 可用 # escape=` 改成反引号）时下一行接着算同一条，续行里的注释行同样跳过。
     */
    private static List<TemplateVariableCheckDTO.StructureError> checkDockerfile(String content) {
        String[] lines = content.replace("\r", "").split("\n", -1);
        char escape = '\\';
        // 文件开头连续的 # key=value 是 parser directive，只认 escape
        for (String line : lines) {
            Matcher directive = DOCKER_DIRECTIVE.matcher(line.trim());
            if (!directive.matches()) {
                break;
            }
            if ("escape".equalsIgnoreCase(directive.group(1)) && "`".equals(directive.group(2))) {
                escape = '`';
            }
        }

        List<TemplateVariableCheckDTO.StructureError> errors = new ArrayList<>();
        int i = 0;
        while (i < lines.length) {
            String trimmed = lines[i].trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                i++;
                continue;
            }
            int lineNumber = i + 1;
            StringBuilder instruction = new StringBuilder(stripEscape(trimmed, escape));
            boolean continued = trimmed.charAt(trimmed.length() - 1) == escape;
            i++;
            while (continued && i < lines.length) {
                String next = lines[i].trim();
                i++;
                if (next.startsWith("#")) {
                    continue;
                }
                if (next.isEmpty()) {
                    continue;
                }
                instruction.append(' ').append(stripEscape(next, escape));
                continued = next.charAt(next.length() - 1) == escape;
            }
            String text = instruction.toString().trim();
            String[] parts = text.split("\\s+", 2);
            String keyword = parts[0].toUpperCase(Locale.ROOT);
            if ("ARG".equals(keyword)) {
                continue;
            }
            if (!"FROM".equals(keyword)) {
                errors.add(error(lineNumber, "第一条指令应为 FROM（注释、空行和 ARG 可以写在它前面），这里是 " + parts[0]));
            } else if (parts.length < 2 || parts[1].trim().isEmpty()) {
                errors.add(error(lineNumber, "FROM 后面要写基础镜像"));
            }
            return errors;
        }
        errors.add(error(null, "缺少 FROM 指令，docker build 需要以 FROM 指定基础镜像"));
        return errors;
    }

    private static String stripEscape(String line, char escape) {
        return line.charAt(line.length() - 1) == escape ? line.substring(0, line.length() - 1) : line;
    }

    // ---------------------------------------------------------------- YAML

    private static List<TemplateVariableCheckDTO.StructureError> checkManifest(String type, String expectedKind, String content) {
        List<TemplateVariableCheckDTO.StructureError> errors = new ArrayList<>();
        String rendered = PipelineTemplateRenderer.render(content.replace("\r", ""), sampleVariables(type));

        List<Node> documents = new ArrayList<>();
        try {
            for (Node node : new Yaml().composeAll(new StringReader(rendered))) {
                if (!isEmptyDocument(node)) {
                    documents.add(node);
                }
            }
        } catch (MarkedYAMLException e) {
            errors.add(error(lineOf(e.getProblemMark() != null ? e.getProblemMark() : e.getContextMark()),
                    "YAML 格式错误：" + yamlProblem(e)));
            return errors;
        } catch (YAMLException e) {
            errors.add(error(null, "YAML 格式错误：" + e.getMessage()));
            return errors;
        }

        if (documents.isEmpty()) {
            errors.add(error(null, "没有任何 YAML 内容"));
            return errors;
        }

        Integer firstKindLine = null;
        boolean kindFound = false;
        String singleKind = null;
        for (Node document : documents) {
            if (!(document instanceof MappingNode)) {
                errors.add(error(lineOf(document.getStartMark()), "顶层应为 apiVersion: …、kind: … 这样的键值结构"));
                continue;
            }
            MappingNode mapping = (MappingNode) document;
            ScalarNode apiVersion = scalarValue(mapping, "apiVersion");
            ScalarNode kind = scalarValue(mapping, "kind");
            Node metadata = value(mapping, "metadata");
            ScalarNode name = metadata instanceof MappingNode ? scalarValue((MappingNode) metadata, "name") : null;

            if (isBlank(apiVersion)) {
                errors.add(error(lineOf(mapping.getStartMark()), "缺少 apiVersion"));
            }
            if (isBlank(kind)) {
                errors.add(error(lineOf(mapping.getStartMark()), "缺少 kind"));
            } else {
                if (firstKindLine == null) {
                    firstKindLine = lineOf(kind.getStartMark());
                    singleKind = kind.getValue().trim();
                }
                if (expectedKind.equals(kind.getValue().trim())) {
                    kindFound = true;
                }
            }
            if (isBlank(name)) {
                // 有 metadata 时指向 metadata 那一行，没有时指向 kind（或文档开头）
                Node at = metadata != null ? key(mapping, "metadata") : (kind != null ? kind : mapping);
                errors.add(error(lineOf(at.getStartMark()), "缺少 metadata.name"));
            }
        }

        if (!kindFound && firstKindLine != null) {
            if (documents.size() == 1) {
                errors.add(error(firstKindLine, "kind 是 " + singleKind + "，" + expectedKind + " 模版应为 " + expectedKind
                        + "（区分大小写）"));
            } else {
                errors.add(error(firstKindLine, "没有 kind: " + expectedKind + " 的文档，" + expectedKind
                        + " 模版至少要有一个"));
            }
        }
        errors.sort((a, b) -> Integer.compare(a.getLine() == null ? 0 : a.getLine(), b.getLine() == null ? 0 : b.getLine()));
        return errors;
    }

    /**
     * 示例变量表：用和部署时相同的方法生成（{@link PipelineTemplateRenderer#buildVariables}），
     * 再给检查器列出但这里没有值的变量补上示例值，保证平台变量都会被替换。
     */
    static Map<String, String> sampleVariables(String type) {
        PipelineExecutionContext context = new PipelineExecutionContext();
        PipelineExecutionContext.ServiceInfo service = new PipelineExecutionContext.ServiceInfo();
        service.setName("demo-app");
        service.setCode("demo-app");
        service.setK8sDeployment("demo-app");
        service.setBranch("main");
        service.setServicePort(8080);
        context.setService(service);
        PipelineExecutionContext.EnvironmentInfo environment = new PipelineExecutionContext.EnvironmentInfo();
        environment.setName("dev");
        environment.setK8sNamespace("default");
        context.setEnvironment(environment);

        Map<String, String> stepParams = new HashMap<>();
        stepParams.put("imageFullName", "registry.example.com/demo/demo-app:1.0.0");
        stepParams.put("imageTag", "1.0.0");
        stepParams.put("commitId", "0123456789abcdef");
        Map<String, String> variables = PipelineTemplateRenderer.buildVariables(context, stepParams);
        for (TemplateVariableCheckDTO.Variable variable : PipelineTemplateVariableChecker.supportedVariables(type)) {
            variables.putIfAbsent(variable.getName(), "demo");
        }
        return variables;
    }

    private static boolean isEmptyDocument(Node node) {
        if (node == null) {
            return true;
        }
        if (node instanceof ScalarNode) {
            ScalarNode scalar = (ScalarNode) node;
            return Tag.NULL.equals(scalar.getTag()) || scalar.getValue() == null || scalar.getValue().trim().isEmpty();
        }
        return false;
    }

    private static NodeTuple entry(MappingNode mapping, String key) {
        for (NodeTuple tuple : mapping.getValue()) {
            Node keyNode = tuple.getKeyNode();
            if (keyNode instanceof ScalarNode && key.equals(((ScalarNode) keyNode).getValue())) {
                return tuple;
            }
        }
        return null;
    }

    private static Node key(MappingNode mapping, String key) {
        NodeTuple tuple = entry(mapping, key);
        return tuple == null ? null : tuple.getKeyNode();
    }

    private static Node value(MappingNode mapping, String key) {
        NodeTuple tuple = entry(mapping, key);
        return tuple == null ? null : tuple.getValueNode();
    }

    private static ScalarNode scalarValue(MappingNode mapping, String key) {
        Node node = value(mapping, key);
        return node instanceof ScalarNode ? (ScalarNode) node : null;
    }

    private static boolean isBlank(ScalarNode node) {
        return node == null || Tag.NULL.equals(node.getTag()) || node.getValue() == null || node.getValue().trim().isEmpty();
    }

    private static Integer lineOf(Mark mark) {
        return mark == null ? null : mark.getLine() + 1;
    }

    private static String yamlProblem(MarkedYAMLException e) {
        String problem = e.getProblem() != null ? e.getProblem() : e.getMessage();
        if (e.getContext() != null) {
            problem = e.getContext() + "，" + problem;
        }
        return problem.replace("\n", " ").trim();
    }

    private static TemplateVariableCheckDTO.StructureError error(Integer line, String message) {
        TemplateVariableCheckDTO.StructureError error = new TemplateVariableCheckDTO.StructureError();
        error.setLine(line);
        error.setMessage(message);
        return error;
    }
}
