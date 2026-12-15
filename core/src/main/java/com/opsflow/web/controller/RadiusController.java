package com.opsflow.web.controller;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.integration.radius.RadiusAuthenticator;
import com.opsflow.integration.radius.RadiusConfigService;
import com.opsflow.integration.radius.RadiusServerResult;
import com.opsflow.integration.radius.RadiusSettings;
import com.opsflow.web.security.GrantGuard;
import com.opsflow.web.security.RequiresPermission;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * RADIUS 登录配置（社区版）。共享密钥只写不读。
 */
@RestController
@RequestMapping("/api/system/radius")
@RequiresPermission("system:config")
public class RadiusController {

    @Autowired
    private RadiusConfigService radiusConfigService;

    @Autowired
    private RadiusAuthenticator radiusAuthenticator;

    @Autowired
    private GrantGuard grantGuard;

    @GetMapping
    public Map<String, Object> getConfig() {
        return radiusConfigService.view();
    }

    @PutMapping
    public Map<String, Object> saveConfig(@RequestBody Map<String, Object> body) {
        Object role = body != null ? body.get("defaultRole") : null;
        if (role != null) {
            // 角色要存在；有变化时只能选不超出自己权限范围的角色，没变化时照常保存其他字段（同 LDAP）
            grantGuard.assertDefaultRoleAllowed(String.valueOf(role), radiusConfigService.load().getDefaultRole());
        }
        radiusConfigService.save(body);
        return radiusConfigService.view();
    }

    /**
     * 测试连接：用表单里的配置（未保存也可以；共享密钥留空则用同一主机+端口已保存的）和测试账号，
     * 逐台各发一次 Access-Request，显示每台的结果。不建号、不登录、不计失败次数。
     */
    @PostMapping("/test")
    public Map<String, Object> test(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> result = new LinkedHashMap<>();
        String testUser = body != null && body.get("testUsername") != null ? String.valueOf(body.get("testUsername")).trim() : "";
        String testPassword = body != null && body.get("testPassword") != null ? String.valueOf(body.get("testPassword")) : "";
        if (!StringUtils.hasText(testUser) || testPassword.isEmpty()) {
            // RADIUS 没有「只连不认证」的请求，必须用一个账号发 Access-Request 才知道服务器通不通
            result.put("success", false);
            result.put("message", "请填写测试账号和密码：RADIUS 要用一个账号发起认证才能判断服务器是否连通");
            return result;
        }
        RadiusSettings settings;
        try {
            settings = radiusConfigService.merge(body);
        } catch (BusinessException e) {
            result.put("success", false);
            result.put("message", e.getMessage());
            return result;
        }
        String err = settings.validate();
        if (err != null) {
            result.put("success", false);
            result.put("message", err);
            return result;
        }
        List<RadiusServerResult> results = radiusAuthenticator.test(settings, testUser, testPassword);
        List<Map<String, Object>> servers = new ArrayList<>();
        int accepted = 0;
        for (RadiusServerResult r : results) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("server", r.getServer());
            m.put("outcome", r.getOutcome().name());
            m.put("message", r.getMessage());
            m.put("elapsedMs", r.getElapsedMs());
            servers.add(m);
            if (r.getOutcome() == RadiusServerResult.Outcome.ACCEPT) {
                accepted++;
            }
        }
        result.put("success", accepted == results.size());
        result.put("message", accepted == results.size()
                ? "全部 " + results.size() + " 台服务器认证通过"
                : results.size() + " 台服务器中 " + accepted + " 台认证通过，其余见下方每台的结果");
        result.put("servers", servers);
        return result;
    }
}
