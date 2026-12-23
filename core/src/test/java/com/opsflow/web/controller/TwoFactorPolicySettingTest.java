package com.opsflow.web.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.dao.mapper.SystemConfigMapper;
import com.opsflow.dao.mapper.UserRoleMapper;
import com.opsflow.dao.model.User;
import com.opsflow.service.TwoFactorService;
import com.opsflow.service.TwoFactorService.Policy;
import com.opsflow.service.impl.PermissionServiceImpl;
import com.opsflow.service.impl.TwoFactorTestSupport;
import com.opsflow.web.exception.GlobalExceptionHandler;
import com.opsflow.web.interceptor.AuthInterceptor;
import com.opsflow.web.security.SessionAccountChecker;
import com.opsflow.web.security.SessionPermissionResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 管理员设置两步验证策略：只能选关闭或全员强制，「用户自愿开启」（optional）已取消；
 * 改成全员强制后，管理员当前的登录不受影响，可以接着绑定，也可以改回关闭。请求都经过登录和权限拦截器。
 */
class TwoFactorPolicySettingTest {

    private static final String CANCELLED = "「用户自愿开启」已取消，请选择「关闭」或「全员强制」";

    private final TwoFactorTestSupport t = new TwoFactorTestSupport();
    private final MockHttpSession session = new MockHttpSession();
    private final ObjectMapper json = new ObjectMapper();
    private String policy = "off";
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        User admin = new User();
        admin.setId(1L);
        admin.setUsername("admin");
        admin.setSource("local");
        admin.setStatus(1);
        when(t.userMapper.selectById(1L)).thenReturn(admin);
        when(t.config.get(TwoFactorService.CONFIG_TYPE, TwoFactorService.POLICY_KEY)).thenAnswer(inv -> policy);
        doAnswer(inv -> {
            Map<String, String> values = inv.getArgument(1);
            policy = values.getOrDefault(TwoFactorService.POLICY_KEY, policy);
            return null;
        }).when(t.config).saveBatch(anyString(), any());

        SessionAccountChecker checker = new SessionAccountChecker();
        ReflectionTestUtils.setField(checker, "userMapper", t.userMapper);

        UserRoleMapper userRoleMapper = mock(UserRoleMapper.class);
        when(userRoleMapper.selectPermissionCodesByUserId(1L)).thenReturn(Collections.singletonList("system:config"));
        PermissionServiceImpl permissionService = new PermissionServiceImpl();
        ReflectionTestUtils.setField(permissionService, "userRoleMapper", userRoleMapper);
        SessionPermissionResolver resolver = new SessionPermissionResolver();
        ReflectionTestUtils.setField(resolver, "permissionService", permissionService);
        AuthInterceptor interceptor = new AuthInterceptor();
        ReflectionTestUtils.setField(interceptor, "permissionService", permissionService);
        ReflectionTestUtils.setField(interceptor, "sessionPermissionResolver", resolver);
        ReflectionTestUtils.setField(interceptor, "sessionAccountChecker", checker);

        SystemConfigController settings = new SystemConfigController();
        ReflectionTestUtils.setField(settings, "systemConfigService", t.config);
        ReflectionTestUtils.setField(settings, "systemConfigMapper", mock(SystemConfigMapper.class));
        TwoFactorController own = new TwoFactorController();
        ReflectionTestUtils.setField(own, "twoFactorService", t.service);
        ReflectionTestUtils.setField(own, "userMapper", t.userMapper);
        ReflectionTestUtils.setField(own, "sessionAccountChecker", checker);
        ReflectionTestUtils.setField(own, "clock", (java.util.function.LongSupplier) t.now::get);
        mvc = MockMvcBuilders.standaloneSetup(settings, own)
                .setControllerAdvice(new GlobalExceptionHandler())
                .addInterceptors(interceptor).build();

        session.setAttribute("authenticated", true);
        session.setAttribute("userId", 1L);
        session.setAttribute("user", "admin");
        checker.remember(session, 1L);
    }

    // ---------- optional 不能再设置 ----------

    @ParameterizedTest
    @ValueSource(strings = {"optional", " Optional ", "OPTIONAL"})
    void 批量保存_不再接受用户自愿开启(String value) throws Exception {
        assertRejected(save("security", "twoFactorPolicy", value));
    }

    @Test
    void 单条保存_不再接受用户自愿开启() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("configType", "security");
        body.put("configKey", "twoFactorPolicy");
        body.put("configValue", "optional");
        assertRejected(postJson("/api/system/config", body));
    }

    /** config_type、config_key 列按不区分大小写比较，换个写法也会改到同一行，不能绕过校验 */
    @Test
    void 类型和键换大小写也不能绕过() throws Exception {
        assertRejected(save(" Security ", "twofactorpolicy", "optional"));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("configType", "SECURITY");
        body.put("configKey", " TWOFACTORPOLICY ");
        body.put("configValue", "optional");
        assertRejected(postJson("/api/system/config", body));
    }

    @Test
    void 已是用户自愿开启的老环境_照旧生效_再存一次也拒绝_可以改选() throws Exception {
        policy = "optional";
        assertEquals(Policy.OPTIONAL, t.service.policy());
        assertRejected(save("security", "twoFactorPolicy", "optional"));
        assertEquals(Policy.OPTIONAL, t.service.policy());

        assertEquals(200, save("security", "twoFactorPolicy", "required").getStatus());
        assertEquals(Policy.REQUIRED, t.service.policy());
    }

    // ---------- 开启全员强制时，当前登录照常可用 ----------

    @Test
    void 改成全员强制后_未绑定的管理员不用重新登录就能绑定() throws Exception {
        assertEquals(200, save("security", "twoFactorPolicy", "required").getStatus());

        JsonNode status = read(call(get("/api/auth/two-factor/status")));
        assertEquals("required", status.get("policy").asText());
        assertFalse(status.get("enrolled").asBoolean());
        assertFalse(status.get("mustEnroll").asBoolean(), "当前登录不加强制绑定标记");

        JsonNode start = read(postJson("/api/auth/two-factor/enroll/start", Collections.emptyMap()));
        assertTrue(start.get("success").asBoolean(), start.toString());
        JsonNode done = read(postJson("/api/auth/two-factor/enroll/confirm",
                Collections.singletonMap("code", t.codeNow(start.get("secret").asText()))));
        assertTrue(done.get("success").asBoolean());
        assertEquals(10, done.get("recoveryCodes").size());
        assertTrue(t.service.isEnrolled(1L));

        assertEquals(200, save("security", "twoFactorPolicy", "required").getStatus(), "绑定后当前登录仍可用");
    }

    @Test
    void 改成全员强制后_没绑定成功也能用当前登录改回关闭() throws Exception {
        assertEquals(200, save("security", "twoFactorPolicy", "required").getStatus());
        JsonNode start = read(postJson("/api/auth/two-factor/enroll/start", Collections.emptyMap()));
        assertEquals("two_factor.code_invalid", read(postJson("/api/auth/two-factor/enroll/confirm",
                Collections.singletonMap("code", t.wrongCode(start.get("secret").asText())))).get("code").asText());

        assertEquals(200, save("security", "twoFactorPolicy", "off").getStatus());
        assertEquals(Policy.OFF, t.service.policy());
        assertFalse(t.service.isEnrolled(1L));
    }

    private void assertRejected(MockHttpServletResponse response) throws Exception {
        String content = response.getContentAsString(StandardCharsets.UTF_8);
        assertEquals(400, response.getStatus(), content);
        assertTrue(content.contains(CANCELLED), content);
        verify(t.config, never()).save(any(), any(), any(), any());
        verify(t.config, never()).saveBatch(any(), any());
    }

    private MockHttpServletResponse save(String type, String key, String value) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("configType", type);
        body.put("values", Collections.singletonMap(key, value));
        return postJson("/api/system/config/batch", body);
    }

    private MockHttpServletResponse postJson(String path, Object body) throws Exception {
        return call(post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.session(session)).andReturn().getResponse();
    }

    private JsonNode read(MockHttpServletResponse response) throws Exception {
        assertEquals(200, response.getStatus());
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }
}
