package com.opsflow.web.controller;

import com.opsflow.integration.oidc.OidcClient;
import com.opsflow.integration.oidc.OidcException;
import com.opsflow.integration.oidc.OidcProviderService;
import com.opsflow.integration.oidc.OidcSettings;
import com.opsflow.web.security.GrantGuard;
import com.opsflow.web.security.RequiresPermission;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 「登录方式 → OIDC」：OIDC 身份源的增删改查和测试连接，权限 system:config（同 LDAP）。
 * 返回值不含明文 Client Secret；首次登录默认角色不能超出自己的权限（同 LDAP 默认角色）。
 */
@RestController
@RequestMapping("/api/system/login-providers")
@RequiresPermission("system:config")
public class LoginProviderController {

    @Autowired
    private OidcProviderService providerService;

    @Autowired
    private OidcClient oidcClient;

    @Autowired
    private GrantGuard grantGuard;

    @GetMapping
    public List<Map<String, Object>> list() {
        return providerService.list();
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody Map<String, Object> form) {
        checkRole(form, OidcSettings.DEFAULT_ROLE);
        return providerService.create(form);
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable Long id, @RequestBody Map<String, Object> form) {
        checkRole(form, providerService.load(id).getAutoCreateRole());
        return providerService.update(id, form);
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable Long id) {
        providerService.delete(id);
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        return result;
    }

    /**
     * 用表单里的值测试（Client Secret 留空或掩码时用已保存的），不写库。
     * 表单可带 {@code id}（编辑已有身份源时）；返回 {@code {success, message}}。
     */
    @PostMapping("/test")
    public Map<String, Object> test(@RequestBody(required = false) Map<String, Object> form) {
        Map<String, Object> f = form != null ? form : new HashMap<>();
        Object rawId = f.get("id");
        Long id = rawId == null || String.valueOf(rawId).isEmpty() ? null : Long.valueOf(String.valueOf(rawId));
        OidcSettings settings = providerService.merge(id, f);
        Map<String, Object> result = new HashMap<>();
        try {
            result.put("message", oidcClient.test(settings));
            result.put("success", true);
        } catch (OidcException e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    private void checkRole(Map<String, Object> form, String storedRole) {
        Object role = form != null ? form.get("autoCreateRole") : null;
        if (role != null && !String.valueOf(role).trim().isEmpty()) {
            grantGuard.assertDefaultRoleAllowed(String.valueOf(role).trim(), storedRole);
        }
    }
}
