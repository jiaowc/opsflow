package com.opsflow.web.controller;

import com.opsflow.spi.LoginEntry;
import com.opsflow.spi.LoginEntryProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 登录页的外部登录入口：汇总核心（OIDC 身份源）和扩展（企业版的飞书、企业微信、钉钉）提供的入口。
 * 登录前可访问（见 WebMvcConfig）。
 */
@Slf4j
@RestController
public class LoginEntryController {

    /** 只放行站内的登录地址：/api/auth/<方式>/login 或 /api/auth/<方式>/<标识>/login */
    static final Pattern LOGIN_URL = Pattern.compile("^/api/auth/[a-z]+(/[a-z0-9-]+)?/login$");

    @Autowired(required = false)
    private List<LoginEntryProvider> providers = new ArrayList<>();

    /** 按 order 排序的 {@code [{id, type, label 或 labelKey, loginUrl}]}；某个提供方出错时跳过它 */
    @GetMapping("/api/auth/login-entries")
    public List<Map<String, Object>> entries() {
        List<LoginEntry> all = new ArrayList<>();
        for (LoginEntryProvider provider : providers) {
            try {
                List<LoginEntry> entries = provider.loginEntries();
                if (entries != null) {
                    all.addAll(entries);
                }
            } catch (RuntimeException e) {
                log.warn("读取登录页入口失败，已跳过: {}, {}", provider.getClass().getSimpleName(), e.getMessage());
            }
        }
        return all.stream()
                .filter(Objects::nonNull)
                .filter(e -> e.getLoginUrl() != null && LOGIN_URL.matcher(e.getLoginUrl()).matches())
                .sorted(Comparator.comparingInt(LoginEntry::getOrder))
                .map(LoginEntry::toView)
                .collect(Collectors.toList());
    }
}
