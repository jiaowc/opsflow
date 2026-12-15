package com.opsflow.integration.radius;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * RADIUS 认证：按顺序问各台服务器。
 * <ul>
 *   <li>收到 Access-Accept：通过；</li>
 *   <li>收到 Access-Reject：用户名或密码错误，不再试下一台；</li>
 *   <li>收到 Access-Challenge：第一版不支持，不再试下一台；</li>
 *   <li>超时、连不上、响应校验不通过：试下一台；都不行时报「服务不可用」（不计登录失败次数）。</li>
 * </ul>
 * 整次登录最多等 {@link #MAX_TOTAL_MS} 毫秒。
 */
@Slf4j
@Component
public class RadiusAuthenticator {

    /** 整次登录最长等待时间，超过后不再试剩下的服务器 */
    static final long MAX_TOTAL_MS = 12_000L;
    static final int MAX_USERNAME_BYTES = 253;
    /** RFC 2865：User-Password 最长 128 字节（「密码+动态码」拼在一起也算在内） */
    static final int MAX_PASSWORD_BYTES = 128;

    /**
     * @return 认证通过的服务器（host:port）
     */
    public String authenticate(RadiusSettings settings, String username, String password) throws RadiusAuthException {
        checkInput(username, password);
        String err = settings.validate();
        if (err != null) {
            throw new RadiusAuthException(RadiusAuthException.Reason.CONFIG, err);
        }
        long deadline = System.nanoTime() + MAX_TOTAL_MS * 1_000_000L;
        List<RadiusServerResult> failures = new ArrayList<>();
        for (RadiusSettings.Server server : settings.getServers()) {
            if (System.nanoTime() >= deadline) {
                break;
            }
            RadiusServerResult result = RadiusClient.exchange(server, settings, username, password, deadline);
            switch (result.getOutcome()) {
                case ACCEPT:
                    return result.getServer();
                case REJECT:
                    throw new RadiusAuthException(RadiusAuthException.Reason.BAD_CREDENTIALS, "用户名或密码错误");
                case CHALLENGE:
                    throw new RadiusAuthException(RadiusAuthException.Reason.CHALLENGE, result.getMessage());
                default:
                    log.warn("RADIUS 服务器没有给出有效响应，试下一台: {} {} {}", result.getServer(), result.getOutcome(), result.getMessage());
                    failures.add(result);
            }
        }
        String detail = failures.isEmpty() ? "整次登录超过 " + MAX_TOTAL_MS + " 毫秒"
                : failures.stream().map(r -> r.getServer() + " " + r.getMessage()).collect(Collectors.joining("；"));
        throw new RadiusAuthException(RadiusAuthException.Reason.UNAVAILABLE, "所有 RADIUS 服务器都没有给出有效响应：" + detail);
    }

    /**
     * 测试连接：用测试账号逐台各发一次（互不影响），返回每台的结果。不建号、不登录。
     */
    public List<RadiusServerResult> test(RadiusSettings settings, String username, String password) {
        List<RadiusServerResult> results = new ArrayList<>();
        for (RadiusSettings.Server server : settings.getServers()) {
            long deadline = System.nanoTime() + (long) settings.getTimeoutMs() * (1 + settings.getRetries()) * 1_000_000L;
            results.add(RadiusClient.exchange(server, settings, username, password, deadline));
        }
        return results;
    }

    /** 用户名、密码本身不合法时不发请求，按用户名或密码错误处理 */
    static void checkInput(String username, String password) throws RadiusAuthException {
        if (username == null || username.trim().isEmpty()) {
            throw new RadiusAuthException(RadiusAuthException.Reason.BAD_CREDENTIALS, "用户名不能为空");
        }
        if (password == null || password.isEmpty()) {
            throw new RadiusAuthException(RadiusAuthException.Reason.BAD_CREDENTIALS, "密码不能为空");
        }
        for (int i = 0; i < username.length(); i++) {
            char c = username.charAt(i);
            if (c < 0x20 || c == 0x7f) {
                throw new RadiusAuthException(RadiusAuthException.Reason.BAD_CREDENTIALS, "用户名含非法字符");
            }
        }
        if (username.getBytes(StandardCharsets.UTF_8).length > MAX_USERNAME_BYTES) {
            throw new RadiusAuthException(RadiusAuthException.Reason.BAD_CREDENTIALS, "用户名过长");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw new RadiusAuthException(RadiusAuthException.Reason.BAD_CREDENTIALS, "密码过长（RADIUS 最长 128 字节）");
        }
    }
}
