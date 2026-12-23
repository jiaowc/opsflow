package com.opsflow.web.controller;

import com.opsflow.service.account.ExternalIdentityBindingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpSession;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 个人设置里的「登录方式」：查看、自助绑定、解绑外部登录方式（规则见 {@link ExternalIdentityBindingService}）。
 * 登录后即可使用，只操作当前用户自己的账号；失败时按业务异常返回 400 和原因。
 */
@RestController
@RequestMapping("/api/auth/identities")
public class ExternalIdentityController {

    @Autowired
    private ExternalIdentityBindingService bindingService;

    /** {@code [{provider, label 或 labelKey, bound}]} */
    @GetMapping
    public List<Map<String, Object>> list(HttpSession session) {
        Object userId = session.getAttribute("userId");
        return bindingService.list(userId instanceof Long ? (Long) userId : null);
    }

    /** 发起绑定：body {@code {password}}，成功返回 {@code {success:true, redirect}}，前端整页跳到 redirect */
    @PostMapping("/{provider}/bind")
    public Map<String, Object> bind(@PathVariable String provider,
                                    @RequestBody(required = false) Map<String, String> body, HttpSession session) {
        String redirect = bindingService.start(session, provider, body != null ? body.get("password") : null);
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("redirect", redirect);
        return result;
    }

    @DeleteMapping("/{provider}")
    public Map<String, Object> unbind(@PathVariable String provider, HttpSession session) {
        bindingService.unbind(session, provider);
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        return result;
    }
}
