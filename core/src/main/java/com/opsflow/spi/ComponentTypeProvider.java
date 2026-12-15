package com.opsflow.spi;

import com.opsflow.dao.model.Component;

import java.util.Map;

/**
 * 由扩展提供的一种组件类型（如企业版的配置中心 Nacos、Apollo）。可以有多个实现，按 {@link #type()} 区分。
 * <p>核心只用它做组件页的「检测」：{@code ComponentController} 测试连接时，镜像仓库类组件之外，
 * 先按 component.type 找已注册的实现，找到就交给它，找不到再走核心内置的类型（GitLab、GitHub、通用 Git、Nexus、K8s）。
 * 社区版没有实现，行为和以前一样。</p>
 * <p>界面上的类型下拉由扩展脚本调用 {@code window.registerComponentType(...)} 注册（见 system.js），和本接口配套使用。</p>
 */
public interface ComponentTypeProvider {

    /** 组件类型，即 component.type，小写，如 nacos */
    String type();

    /** 界面上显示的名称 */
    String displayName();

    /**
     * 是否必须配置凭据。为 true 时核心先检查组件是否关联了凭据或填写了认证信息，没有就直接提示，不调用 {@link #testConnection}；
     * 为 false 时（如服务端可以不开鉴权的 Nacos）直接调用，由实现自己处理没有凭据的情况。
     */
    default boolean requiresAuth() {
        return true;
    }

    /**
     * 组件页「检测」：返回 success（Boolean）和 message（String），格式和核心内置类型一致。
     * 抛出的异常由调用方转成失败结果。
     */
    Map<String, Object> testConnection(Component component);
}
