package com.opsflow.integration.registry;

import lombok.Data;

/**
 * 镜像全名拆分结果：registry/namespace/repository:tag。
 * <p>namespace 取路径第一段（Harbor 的项目），repository 是剩余路径；只有一段时 namespace 为 library（与 Harbor 默认项目一致）。</p>
 */
@Data
public class ImageRef {

    private String registry;
    private String namespace;
    private String repository;
    private String tag;

    /** 仓库内完整路径（不含主机和 tag），Registry v2 API 用 */
    public String getPath() {
        if (namespace == null || namespace.isEmpty()) {
            return repository;
        }
        return namespace + "/" + repository;
    }

    /**
     * 解析 harbor.example.com/project/repository:tag；没有主机段时 registry 为 null。
     */
    public static ImageRef parse(String imageFullName) {
        ImageRef info = new ImageRef();
        if (imageFullName == null) {
            return info;
        }
        String image = RegistryAddress.stripScheme(imageFullName);
        int firstSlash = image.indexOf('/');
        if (firstSlash <= 0) {
            return info;
        }
        info.setRegistry(image.substring(0, firstSlash));
        String path = image.substring(firstSlash + 1);

        int at = path.indexOf('@');
        if (at > 0) {
            info.setTag(path.substring(at + 1));
            path = path.substring(0, at);
        } else {
            int colonIndex = path.lastIndexOf(':');
            if (colonIndex > 0) {
                info.setTag(path.substring(colonIndex + 1));
                path = path.substring(0, colonIndex);
            } else {
                info.setTag("latest");
            }
        }

        int secondSlash = path.indexOf('/');
        if (secondSlash > 0) {
            info.setNamespace(path.substring(0, secondSlash));
            info.setRepository(path.substring(secondSlash + 1));
        } else {
            info.setNamespace("library");
            info.setRepository(path);
        }
        return info;
    }
}
