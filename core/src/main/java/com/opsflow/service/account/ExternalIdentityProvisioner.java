package com.opsflow.service.account;

import com.opsflow.dao.model.AuditLog;
import com.opsflow.dao.model.User;
import com.opsflow.service.AuditLogService;
import com.opsflow.service.ExternalIdentityService;
import com.opsflow.web.audit.AuditActionResolver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/**
 * 外部登录（OIDC 身份源、企业版的企业微信 / 钉钉等）「首次登录自动创建账号」和登录时资料同步的公共步骤：
 * <ul>
 *   <li>用户名：外部资料里的姓名（允许中文等各国文字，空格和符号换成 _）；不可用时用邮箱 @ 前面的部分，再不行用外部用户 ID；
 *       与已有用户名冲突时加数字后缀（张三-2）；</li>
 *   <li>姓名、邮箱、手机号取外部资料，拿不到就留空；按配置分配默认角色；来源为 {@link ExternalLoginMethod#getSource()}；</li>
 *   <li>外部用户 ID 写进 user_external_identity（登录方式为 {@link ExternalLoginMethod#getIdentityProvider()}），下次直接按它找到这个账号；</li>
 *   <li>只新建，绝不按邮箱、手机号或用户名去关联已有账号；密码不可用，不能账号密码登录；记日志和审计。</li>
 * </ul>
 * 外部用户 ID 由调用方归一化后传入（如企业微信统一小写）。建号的底层步骤复用 {@link ExternalAccountProvisioner}。
 */
@Slf4j
@Service
public class ExternalIdentityProvisioner {

    /** 并发登录抢到同一个用户名时重新取名的次数 */
    private static final int MAX_ATTEMPTS = 3;

    @Autowired
    private ExternalAccountProvisioner accountProvisioner;

    @Autowired
    private ExternalIdentityService externalIdentityService;

    @Autowired
    private AuditLogService auditLogService;

    /**
     * 新建本地账号。
     *
     * @param method   登录方式
     * @param subject  外部用户 ID（已归一化）
     * @param profile  外部资料，可为 null
     * @param roleCode 默认角色代码，空表示不分配
     * @return 新账号；外部用户 ID 为空、取名失败或写外部身份失败时为 null
     */
    public User provision(ExternalLoginMethod method, String subject, ExternalProfile profile, String roleCode) {
        String normalized = subject == null ? null : subject.trim();
        if (!StringUtils.hasText(normalized)) {
            return null;
        }
        String displayName = method.getDisplayName();
        ExternalProfile p = profile != null ? profile : ExternalProfile.empty();
        // 资料里有用户名（如 OIDC 的 preferred_username）时优先用它；没有时按姓名 → 邮箱前缀 → 外部 ID（企业版三家照旧）
        String base = p.getUsername() != null
                ? ExternalAccountProvisioner.preferredUsername(p.getUsername(), p.getEmail(), p.getName(), normalized)
                : ExternalAccountProvisioner.preferredUsername(p.getName(), p.getEmail(), normalized);
        if (base == null) {
            log.warn("{}用户 {} 没有可用的用户名来源，无法自动创建账号", displayName, normalized);
            return null;
        }
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            String username = accountProvisioner.availableUsername(base);
            if (username == null) {
                log.warn("{}用户自动建号失败：用户名 {} 及其后缀都已被占用", displayName, base);
                return null;
            }
            User user;
            try {
                user = accountProvisioner.createAccount(username, p.getName(), p.getEmail(), p.getMobile(), method.getSource());
            } catch (DuplicateKeyException e) {
                // 同时有人建了同名账号：换个名字再试
                continue;
            }
            try {
                externalIdentityService.bind(user.getId(), method.getIdentityProvider(), normalized);
            } catch (RuntimeException e) {
                // 同一个人几乎同时登录两次，另一个请求已经建号并写了对应关系：这次建的账号没有对应关系，不让它登录
                log.warn("{}用户 {} 自动建号后写入对应关系失败，新建的账号 {} 未启用对应关系: {}",
                        displayName, normalized, user.getUsername(), e.getMessage());
                return null;
            }
            accountProvisioner.assignRoleByCode(user, roleCode);
            String roleText = StringUtils.hasText(roleCode) ? roleCode : "(无)";
            log.info("{}用户首次登录，已自动创建本地账号: username={}, defaultRole={}, subject={}",
                    displayName, user.getUsername(), roleText, normalized);
            audit(method, user, roleText);
            return user;
        }
        log.warn("{}用户自动建号失败：用户名 {} 连续 {} 次被并发占用", displayName, base, MAX_ATTEMPTS);
        return null;
    }

    /** 账号来源是否就是该来源（只有这样的账号才按外部资料同步） */
    public static boolean sourceMatches(String source, User user) {
        return user != null && source != null && user.getSource() != null
                && source.equalsIgnoreCase(user.getSource().trim());
    }

    /**
     * 登录时按外部资料同步本地账号的姓名、邮箱、手机号：只同步来源与该登录方式一致的账号
     * （和 LDAP 只同步来源 ldap 的账号一致；管理员手工建、来源为 local 等的账号即使对应了外部 ID 也不改）；
     * 外部空值保留本地值，值没变不写库。规则见 {@link ExternalAccountProvisioner#syncProfile}。
     *
     * @param profile 外部资料，为 null 或全空时不改
     * @return 是否写了库
     */
    public boolean syncProfile(ExternalLoginMethod method, User user, ExternalProfile profile) {
        if (profile == null || !sourceMatches(method.getSource(), user)) {
            return false;
        }
        boolean changed = accountProvisioner.syncProfile(user, profile.getName(), profile.getEmail(), profile.getMobile());
        if (changed) {
            log.info("{}登录：已按外部资料更新本地账号 {} 的姓名 / 邮箱 / 手机号", method.getDisplayName(), user.getUsername());
        }
        return changed;
    }

    private void audit(ExternalLoginMethod method, User user, String roleText) {
        String path = method.getCallbackPath();
        AuditLog entry = new AuditLog();
        entry.setUserId(user.getId());
        entry.setUsername(user.getUsername());
        entry.setModule(AuditActionResolver.moduleName(path));
        entry.setAction(method.getAuditAction());
        entry.setHttpMethod("GET");
        entry.setPath(path);
        entry.setTargetId(String.valueOf(user.getId()));
        entry.setRequestSummary("username=" + user.getUsername() + ", defaultRole=" + roleText + ", source=" + method.getSource());
        entry.setSuccess(1);
        entry.setStatusCode(302);
        entry.setCreateTime(LocalDateTime.now());
        auditLogService.record(entry);
    }
}
