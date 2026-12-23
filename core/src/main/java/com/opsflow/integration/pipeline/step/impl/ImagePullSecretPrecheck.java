package com.opsflow.integration.pipeline.step.impl;

import com.opsflow.integration.pipeline.ImagePullSecret;
import com.opsflow.integration.pipeline.NodeCommandHelper;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 部署前检查拉镜像 Secret：只提示，不让部署失败。
 * <p>
 * 从渲染后的清单里找出实际写着的 imagePullSecrets 名字（变量渲染出来的、模版里写死的都算），
 * 在目标命名空间执行 {@code kubectl get secret <名字> -o name} 判断是否存在。
 * 只用 {@code -o name}（输出 secret/名字），不读 Secret 内容，日志里也不会出现内容。
 * </p>
 */
final class ImagePullSecretPrecheck {

    private ImagePullSecretPrecheck() {
    }

    /**
     * 清单里出现的 imagePullSecrets 名字（按出现顺序去重）；任意层级的 imagePullSecrets 都算（Deployment、Pod、ServiceAccount）。
     *
     * @throws RuntimeException 清单不是合法 YAML（调用方写「无法检查」）
     */
    static Set<String> findNames(List<String> manifests) {
        Set<String> names = new LinkedHashSet<>();
        Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
        for (String manifest : manifests) {
            if (manifest == null || manifest.trim().isEmpty()) {
                continue;
            }
            for (Object document : yaml.loadAll(new StringReader(manifest))) {
                collect(document, names);
            }
        }
        return names;
    }

    private static void collect(Object node, Set<String> names) {
        if (node instanceof Map) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) node).entrySet()) {
                if ("imagePullSecrets".equals(entry.getKey()) && entry.getValue() instanceof List) {
                    for (Object item : (List<?>) entry.getValue()) {
                        Object name = item instanceof Map ? ((Map<?, ?>) item).get("name") : null;
                        if (name != null && !String.valueOf(name).trim().isEmpty()) {
                            names.add(String.valueOf(name).trim());
                        }
                    }
                } else {
                    collect(entry.getValue(), names);
                }
            }
        } else if (node instanceof List) {
            for (Object item : (List<?>) node) {
                collect(item, names);
            }
        }
    }

    /** 名字合法的才拿去查（不合法的 kubectl 会直接报参数错误） */
    static List<String> checkable(Set<String> names) {
        List<String> result = new ArrayList<>();
        for (String name : names) {
            if (ImagePullSecret.isValid(name)) {
                result.add(name);
            }
        }
        return result;
    }

    /** 在部署节点上执行的检查命令：只读，-o name 只输出名字，5 秒超时，错误输出合并进来便于判断 */
    static String buildCommand(String namespace, List<String> names) {
        StringBuilder cmd = new StringBuilder("kubectl -n ").append(NodeCommandHelper.shellQuote(namespace))
                .append(" get secret");
        for (String name : names) {
            cmd.append(' ').append(NodeCommandHelper.shellQuote(name));
        }
        return cmd.append(" -o name --request-timeout=5s 2>&1").toString();
    }

    /**
     * 按 kubectl 的输出写给部署日志的提示（每条一行，以换行结尾）。
     *
     * @param names   清单里出现的全部名字
     * @param output  kubectl 输出（含错误输出）；执行本身失败时可为空
     * @param error   执行失败的原因（连不上部署节点等），没有为 null
     */
    static String describe(String namespace, Set<String> names, String output, String error) {
        StringBuilder sb = new StringBuilder();
        String text = output != null ? output : "";
        List<String> exist = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        for (String name : names) {
            if (!ImagePullSecret.isValid(name)) {
                sb.append("⚠ 警告：清单里的拉镜像 Secret 名「").append(name)
                        .append("」不符合 K8s 资源名规则（是否有没替换的变量？），私有镜像会拉取失败（ImagePullBackOff）。本次照常部署。\n");
            } else if (Pattern.compile("(?m)^secret/" + Pattern.quote(name) + "\\s*$").matcher(text).find()) {
                exist.add(name);
            } else if (Pattern.compile("secrets? \"" + Pattern.quote(name) + "\" not found").matcher(text).find()) {
                missing.add(name);
            } else {
                unknown.add(name);
            }
        }
        if (!exist.isEmpty()) {
            sb.append("拉镜像 Secret 检查：命名空间「").append(namespace).append("」里已有 ")
                    .append(String.join("、", exist)).append('\n');
        }
        for (String name : missing) {
            sb.append("⚠ 警告：命名空间「").append(namespace).append("」里没有拉镜像 Secret「").append(name).append("」。")
                    .append("镜像在私有仓库时会拉取失败（ImagePullBackOff）。")
                    .append("请在该命名空间创建（kubectl -n ").append(namespace).append(" create secret docker-registry ").append(name)
                    .append(" --docker-server=<仓库地址> --docker-username=<账号> --docker-password=<密码>），")
                    .append("或到「环境配置」把「拉镜像 Secret 名」改成已有的 Secret。公开镜像可以忽略。本次照常部署。\n");
        }
        if (!unknown.isEmpty()) {
            String reason;
            if (error != null && !error.trim().isEmpty()) {
                reason = firstLine(error);
            } else if (text.toLowerCase().contains("forbidden")) {
                reason = "当前集群凭据没有读取 Secret 的权限";
            } else {
                reason = firstLine(text);
            }
            sb.append("无法检查拉镜像 Secret「").append(String.join("、", unknown)).append("」是否存在（")
                    .append(reason.isEmpty() ? "原因不明" : reason).append("），本次照常部署。")
                    .append("如果 Pod 出现 ImagePullBackOff，请确认命名空间「").append(namespace).append("」里有这个 Secret。\n");
        }
        return sb.toString();
    }

    private static String firstLine(String text) {
        for (String line : text.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                return trimmed.length() > 200 ? trimmed.substring(0, 200) + "..." : trimmed;
            }
        }
        return "";
    }
}
