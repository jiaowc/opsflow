package com.opsflow.integration.sonar;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/**
 * SonarQube 组件「检测」：
 * <ol>
 *   <li>GET /api/system/status（不带凭据），要求 HTTP 200 且 status=UP；</li>
 *   <li>配了 Token 时 GET /api/authentication/validate（Basic，用户名为 Token、密码为空），要求 valid=true。</li>
 * </ol>
 * 返回 {success, message}，提示里不出现 Token。
 */
@Slf4j
@Component
public class SonarQubeConnectionTester {

    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int READ_TIMEOUT_MS = 10000;
    private static final int MAX_BODY_BYTES = 64 * 1024;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public Map<String, Object> test(String url, String token) {
        String base = SonarQubeAuth.normalizeHostUrl(url);
        if (base == null) {
            return result(false, "SonarQube 地址必须以 http:// 或 https:// 开头");
        }
        try {
            Response status = get(base + "/api/system/status", null);
            if (status.code != 200) {
                return result(false, "访问 " + base + "/api/system/status 返回 HTTP " + status.code + "，请确认地址是 SonarQube 的访问地址");
            }
            JsonNode statusJson = parse(status.body);
            String state = statusJson != null ? statusJson.path("status").asText("") : "";
            String version = statusJson != null ? statusJson.path("version").asText("") : "";
            if (!"UP".equals(state)) {
                return result(false, "SonarQube 当前状态为 " + (state.isEmpty() ? "未知" : state) + "，暂不可用");
            }
            String versionText = version.isEmpty() ? "" : "（版本 " + version + "）";
            if (token == null || token.isEmpty()) {
                return result(true, "SonarQube 可以访问" + versionText + "；组件未配置 Token，未校验认证");
            }
            String basic = "Basic " + Base64.getEncoder().encodeToString((token + ":").getBytes(StandardCharsets.UTF_8));
            Response validate = get(base + "/api/authentication/validate", basic);
            JsonNode validJson = validate.code == 200 ? parse(validate.body) : null;
            if (validJson == null || !validJson.path("valid").asBoolean(false)) {
                return result(false, "SonarQube 可以访问" + versionText + "，但 Token 无效或已过期，请在 SonarQube 里重新生成"
                    + (validate.code != 200 ? "（HTTP " + validate.code + "）" : ""));
            }
            return result(true, "连接成功" + versionText + "，Token 有效");
        } catch (Exception e) {
            log.debug("SonarQube 检测失败: {}", e.getMessage());
            return result(false, "连接失败: " + e.getMessage());
        }
    }

    private static Map<String, Object> result(boolean success, String message) {
        Map<String, Object> r = new HashMap<>();
        r.put("success", success);
        r.put("message", message);
        return r;
    }

    private JsonNode parse(String body) {
        try {
            return body == null || body.isEmpty() ? null : objectMapper.readTree(body);
        } catch (Exception e) {
            return null;
        }
    }

    private static final class Response {
        final int code;
        final String body;

        Response(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    private static Response get(String url, String authorization) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setRequestMethod("GET");
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestProperty("Accept", "application/json");
            if (authorization != null) {
                connection.setRequestProperty("Authorization", authorization);
            }
            int code = connection.getResponseCode();
            InputStream in = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
            return new Response(code, readLimited(in));
        } finally {
            connection.disconnect();
        }
    }

    private static String readLimited(InputStream in) throws Exception {
        if (in == null) {
            return "";
        }
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = stream.read(buf)) > 0 && out.size() < MAX_BODY_BYTES) {
                out.write(buf, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }
}
