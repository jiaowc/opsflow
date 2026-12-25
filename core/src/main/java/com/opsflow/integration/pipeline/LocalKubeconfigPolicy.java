package com.opsflow.integration.pipeline;

import com.opsflow.common.exception.BusinessException;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 能在 OpsFlow 本机使用的 kubeconfig：不能运行外部命令，也不能引用本机文件。
 * <p>集群地址由配置集群的人决定，kubeconfig 里写 tokenFile: 主密钥文件，kubectl 就会把文件内容当令牌发到那个地址。</p>
 * <p>从最外层到 user、cluster 每一层都只允许已知字段：kubectl 用的是另一个 YAML 解析器，对特殊写法的键
 * （如 !!binary、带引号的 &lt;&lt;）理解可能不同，只查找危险字段会漏。</p>
 */
final class LocalKubeconfigPolicy {

    private static final Set<String> ROOT = fields("apiVersion", "kind", "preferences", "clusters", "users",
            "contexts", "current-context", "extensions");
    private static final Set<String> USER_ENTRY = fields("name", "user");
    private static final Set<String> USER = fields("token", "client-certificate-data", "client-key-data",
            "username", "password", "as", "as-uid", "as-groups", "as-user-extra", "extensions");
    private static final Set<String> CLUSTER_ENTRY = fields("name", "cluster");
    private static final Set<String> CLUSTER = fields("server", "certificate-authority-data",
            "insecure-skip-tls-verify", "tls-server-name", "proxy-url", "disable-compression", "extensions");

    private static final Set<String> FILE_FIELDS = fields("tokenFile", "client-certificate", "client-key",
            "certificate-authority");
    private static final Set<String> COMMAND_FIELDS = fields("exec", "auth-provider");

    private final String cluster;
    private final String alternative;

    private LocalKubeconfigPolicy(String cluster, String alternative) {
        this.cluster = cluster;
        this.alternative = alternative;
    }

    /**
     * @param cluster     提示里的集群称呼
     * @param alternative 提示里的另一种做法（改用代理节点）
     */
    static void check(String kubeconfig, String cluster, String alternative) {
        new LocalKubeconfigPolicy(cluster, alternative).check(kubeconfig);
    }

    private void check(String kubeconfig) {
        Object parsed;
        try {
            LoaderOptions options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            parsed = new Yaml(new SafeConstructor(options)).load(kubeconfig);
        } catch (RuntimeException e) {
            // 不带解析器的原始报错：里面会引用 kubeconfig 的内容
            throw new BusinessException(cluster + "的 kubeconfig 不是有效的 YAML，不能在 OpsFlow 本机使用");
        }
        Map<?, ?> root = map(parsed);
        onlyFields(root, ROOT);
        for (Object item : list(root.get("users"))) {
            onlyFields(map(item), USER_ENTRY);
            onlyFields(map(map(item).get("user")), USER);
        }
        for (Object item : list(root.get("clusters"))) {
            onlyFields(map(item), CLUSTER_ENTRY);
            onlyFields(map(map(item).get("cluster")), CLUSTER);
        }
    }

    /** 没有值的字段不起作用，放行 */
    private void onlyFields(Map<?, ?> map, Set<String> allowed) {
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            Object value = entry.getValue();
            if (value != null && !"".equals(value) && !(entry.getKey() instanceof String && allowed.contains(entry.getKey()))) {
                throw refuse(entry.getKey());
            }
        }
    }

    /** 阶段列表只显示失败原因的前 200 字（StageErrorSummary），提示要短到改法不被截掉 */
    private BusinessException refuse(Object key) {
        if (key instanceof String && COMMAND_FIELDS.contains(key)) {
            return new BusinessException(cluster + "的 kubeconfig 用 " + key
                    + " 插件取凭证，会在 OpsFlow 本机运行外部命令，不支持。"
                    + "请换成固定令牌或内嵌证书的 kubeconfig，或" + alternative);
        }
        if (key instanceof String && FILE_FIELDS.contains(key)) {
            return new BusinessException(cluster + "的 kubeconfig 里 " + key
                    + " 引用了文件，会读取 OpsFlow 本机的文件，不支持。"
                    + ("tokenFile".equals(key) ? "请改用 token 直接写令牌" : "请在原机器上用 "
                    + "kubectl config view --raw --flatten 生成内嵌证书的版本")
                    + "，或" + alternative);
        }
        // 只显示像字段名的键：写坏的 kubeconfig 里，键可能是错位的内容
        String name = key instanceof String && ((String) key).matches("[A-Za-z][A-Za-z.-]{0,39}")
                ? "字段 " + key : "无法识别的字段";
        return new BusinessException(cluster + "的 kubeconfig 含有不支持的" + name
                + "，不能在 OpsFlow 本机使用。请删除该字段，或" + alternative);
    }

    private Map<?, ?> map(Object value) {
        if (value == null) {
            return Collections.emptyMap();
        }
        if (value instanceof Map) {
            return (Map<?, ?>) value;
        }
        throw malformed();
    }

    private Collection<?> list(Object value) {
        if (value == null) {
            return Collections.emptyList();
        }
        if (value instanceof List) {
            return (List<?>) value;
        }
        throw malformed();
    }

    private BusinessException malformed() {
        return new BusinessException(cluster + "的 kubeconfig 结构不正确，不能在 OpsFlow 本机使用");
    }

    private static Set<String> fields(String... names) {
        return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(names)));
    }
}
