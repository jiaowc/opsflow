package com.opsflow.integration.pipeline;

import java.util.regex.Pattern;

/**
 * 镜像路径里的命名空间（Harbor 项目）：{@code 仓库/<镜像命名空间>/<服务标识>:<tag>}。
 * <p>
 * 环境可以单独指定「镜像命名空间」；没指定时和以前一样取 K8s 命名空间 → 环境名称 → {@code default}。
 * 镜像制作步骤、环境列表、上线任务的默认值都按 {@link #effective} 计算，保持一致。
 * </p>
 */
public final class ImageNamespace {

    public static final String FALLBACK = "default";
    public static final int MAX_LENGTH = 255;

    /**
     * Harbor 项目名和 Docker 镜像路径段都接受的写法：小写字母、数字，中间可用单个 . _ -。
     * 不允许 /：上线任务按「倒数第二段是项目」解析镜像地址，多一段会被算进仓库地址
     */
    private static final Pattern NAME = Pattern.compile("[a-z0-9]+(?:[._-][a-z0-9]+)*");

    private ImageNamespace() {
    }

    /**
     * 实际使用的镜像命名空间。
     *
     * @param configured   环境（或步骤参数）指定的镜像命名空间，可为空
     * @param k8sNamespace K8s 命名空间，可为空
     * @param envName      环境名称，可为空
     */
    public static String effective(String configured, String k8sNamespace, String envName) {
        for (String value : new String[]{configured, k8sNamespace, envName}) {
            if (value != null && !value.trim().isEmpty()) {
                return value.trim();
            }
        }
        return FALLBACK;
    }

    /**
     * 规整用户填的镜像命名空间：去掉首尾空白，留空返回 null（表示与 K8s 命名空间相同）。
     *
     * @throws IllegalArgumentException 格式不对
     */
    public static String normalize(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String value = raw.trim();
        if (value.length() > MAX_LENGTH || !NAME.matcher(value).matches()) {
            throw new IllegalArgumentException("镜像命名空间格式不对：只能包含小写字母、数字，中间可用 . _ -（不能连用、不能在首尾），"
                    + "不能含 /，最长 " + MAX_LENGTH + " 个字符：" + value);
        }
        return value;
    }
}
