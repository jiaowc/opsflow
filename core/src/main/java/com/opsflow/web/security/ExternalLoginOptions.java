package com.opsflow.web.security;

import com.opsflow.dao.model.User;
import com.opsflow.service.account.ExternalProfile;

import java.util.function.Function;

/**
 * {@link ExternalLoginSupport#finishLogin} 的可选项，由各登录方式按自己的配置给出：
 * <ul>
 *   <li>{@link #notBoundMessage}：外部账号对应不到本地用户、又不自动建号时回跳登录页的提示；</li>
 *   <li>{@link #profileLoader}：按外部用户 ID 取外部资料，可为 null；失败或返回 null 时按空资料处理；</li>
 *   <li>{@link #provisioner}：首次登录自动建号，为 null 表示不自动建号；返回 null 表示建号失败；</li>
 *   <li>{@link #profileSync}：已对应账号每次登录的资料同步，为 null 表示不同步。</li>
 * </ul>
 */
public final class ExternalLoginOptions {

    private String notBoundMessage = "该账号尚未对应到本地用户，请联系管理员";
    private Function<String, ? extends ExternalProfile> profileLoader;
    private Function<ExternalProfile, User> provisioner;
    private ExternalProfileSync profileSync;

    public ExternalLoginOptions notBoundMessage(String message) {
        this.notBoundMessage = message;
        return this;
    }

    public ExternalLoginOptions profileLoader(Function<String, ? extends ExternalProfile> loader) {
        this.profileLoader = loader;
        return this;
    }

    public ExternalLoginOptions provisioner(Function<ExternalProfile, User> provisioner) {
        this.provisioner = provisioner;
        return this;
    }

    public ExternalLoginOptions profileSync(ExternalProfileSync sync) {
        this.profileSync = sync;
        return this;
    }

    public String getNotBoundMessage() {
        return notBoundMessage;
    }

    public Function<String, ? extends ExternalProfile> getProfileLoader() {
        return profileLoader;
    }

    public Function<ExternalProfile, User> getProvisioner() {
        return provisioner;
    }

    public ExternalProfileSync getProfileSync() {
        return profileSync;
    }
}
