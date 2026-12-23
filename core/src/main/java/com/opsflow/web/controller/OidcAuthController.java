package com.opsflow.web.controller;

import com.opsflow.integration.oidc.OidcLoginService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * OIDC 登录的发起和回调（登录前可访问，见 WebMvcConfig；都是浏览器整页跳转的 GET），流程见 {@link OidcLoginService}。
 * 失败时跳回登录页 {@code /index.html?sso_error=原因}。
 */
@RestController
@RequestMapping("/api/auth/oidc/{code}")
public class OidcAuthController {

    @Autowired
    private OidcLoginService loginService;

    @GetMapping("/login")
    public void login(@PathVariable String code, HttpServletRequest request, HttpServletResponse response) throws IOException {
        loginService.startLogin(code, request, response);
    }

    @GetMapping("/callback")
    public void callback(@PathVariable String code,
                         @RequestParam(value = "code", required = false) String authCode,
                         @RequestParam(required = false) String state,
                         @RequestParam(required = false) String error,
                         @RequestParam(value = "error_description", required = false) String errorDescription,
                         HttpServletRequest request, HttpServletResponse response) throws IOException {
        loginService.callback(code, authCode, state, error, errorDescription, request, response);
    }
}
