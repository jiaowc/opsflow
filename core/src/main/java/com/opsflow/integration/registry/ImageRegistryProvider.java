package com.opsflow.integration.registry;

import com.opsflow.dao.model.Component;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 一种镜像仓库（Harbor、通用 Registry v2 等）的实现。
 * <p>按组件类型（{@link #type()}，即 component.type）注册为 Spring Bean，由 {@link ImageRegistryService} 统一调度；
 * 业务代码只依赖 {@link ImageRegistryService}，不直接依赖具体实现。</p>
 */
public interface ImageRegistryProvider {

    /** 组件类型，如 harbor、registry_v2 */
    String type();

    /** 界面上显示的名称 */
    String displayName();

    /**
     * 解析连接信息（地址、docker login 账号密码）。凭据缺失时 username/password 为空，不抛异常；
     * 取临时 token 失败等无法继续的情况抛 {@link RegistryException}。
     */
    RegistryConnection connect(Component component);

    /** 组件页「检测」：返回 success / message */
    Map<String, Object> testConnection(Component component);

    /** 镜像是否存在；查询失败按不存在处理 */
    boolean imageExists(RegistryConnection connection, ImageRef ref);

    /**
     * 某仓库的标签，新的在前。
     *
     * @param namespace  命名空间（Harbor 项目）；可为空
     * @param repository 仓库名（不含命名空间）
     */
    List<String> listTags(RegistryConnection connection, String namespace, String repository);

    /** 能否列出命名空间和仓库（下拉框）；不能时前端改为手填命名空间 */
    default boolean supportsBrowse() {
        return false;
    }

    default List<String> listNamespaces(RegistryConnection connection) {
        return Collections.emptyList();
    }

    /** 命名空间下的仓库名（不含命名空间前缀） */
    default List<String> listRepositories(RegistryConnection connection, String namespace) {
        return Collections.emptyList();
    }

    /** ${harbor} 是否带组件地址里的路径前缀（Harbor 为兼容旧行为只取主机） */
    default boolean usesPathPrefix() {
        return true;
    }
}
