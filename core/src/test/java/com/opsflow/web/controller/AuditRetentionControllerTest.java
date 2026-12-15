package com.opsflow.web.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.dao.mapper.AuditLogMapper;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.mapper.UserRoleMapper;
import com.opsflow.dao.model.User;
import com.opsflow.service.impl.AuditRetentionServiceImpl;
import com.opsflow.service.impl.PermissionServiceImpl;
import com.opsflow.web.audit.AuditActionResolver;
import com.opsflow.web.audit.AuditLogInterceptor;
import com.opsflow.web.exception.GlobalExceptionHandler;
import com.opsflow.web.interceptor.AuthInterceptor;
import com.opsflow.web.security.SessionAccountChecker;
import com.opsflow.web.security.SessionPermissionResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** 审计保留天数接口：经过登录和权限拦截器；只有 audit:view 的能读不能改，改动记审计（新旧值） */
class AuditRetentionControllerTest {

    private static final String PATH = "/api/system/retention/audit";
    private static final String INVALID = "保留天数只能是 0（永久保留）或 30～3650 之间的整数";

    private final Map<String, String> rows = new HashMap<>();
    private final AuditLogMapper auditLogMapper = mock(AuditLogMapper.class);
    private final ObjectMapper json = new ObjectMapper();
    private final MockHttpSession admin = session(1L, "admin");
    private final MockHttpSession auditor = session(2L, "auditor");
    private final MockHttpSession nobody = session(3L, "dev");
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        UserMapper userMapper = mock(UserMapper.class);
        for (long id = 1; id <= 3; id++) {
            User u = new User();
            u.setId(id);
            u.setStatus(1);
            when(userMapper.selectById(id)).thenReturn(u);
        }
        UserRoleMapper userRoleMapper = mock(UserRoleMapper.class);
        when(userRoleMapper.selectPermissionCodesByUserId(1L)).thenReturn(Collections.singletonList("system:config"));
        when(userRoleMapper.selectPermissionCodesByUserId(2L)).thenReturn(Collections.singletonList("audit:view"));
        when(userRoleMapper.selectPermissionCodesByUserId(3L)).thenReturn(Collections.singletonList("pipeline:view"));
        PermissionServiceImpl permissionService = new PermissionServiceImpl();
        ReflectionTestUtils.setField(permissionService, "userRoleMapper", userRoleMapper);
        SessionPermissionResolver resolver = new SessionPermissionResolver();
        ReflectionTestUtils.setField(resolver, "permissionService", permissionService);
        SessionAccountChecker checker = new SessionAccountChecker();
        ReflectionTestUtils.setField(checker, "userMapper", userMapper);
        AuthInterceptor interceptor = new AuthInterceptor();
        ReflectionTestUtils.setField(interceptor, "permissionService", permissionService);
        ReflectionTestUtils.setField(interceptor, "sessionPermissionResolver", resolver);
        ReflectionTestUtils.setField(interceptor, "sessionAccountChecker", checker);

        AuditRetentionServiceImpl service = com.opsflow.service.impl.AuditRetentionServiceImplTestAccess.service(
                rows, auditLogMapper, 180);
        AuditRetentionController controller = new AuditRetentionController();
        ReflectionTestUtils.setField(controller, "auditRetentionService", service);
        ReflectionTestUtils.setField(controller, "sessionPermissionResolver", resolver);
        ReflectionTestUtils.setField(controller, "permissionService", permissionService);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .addInterceptors(interceptor).build();
    }

    @Test
    void 有审计查看权限的能读_不能改不能预览() throws Exception {
        JsonNode s = ok(call(get(PATH), auditor));
        assertEquals(180, s.get("days").asInt());
        assertEquals("config", s.get("source").asText());
        assertEquals(180, s.get("configDays").asInt());
        assertTrue(s.get("enabled").asBoolean());
        assertEquals("03:30", s.get("dailyTime").asText());
        assertEquals(30, s.get("minDays").asInt());
        assertEquals(3650, s.get("maxDays").asInt());
        assertFalse(s.get("canEdit").asBoolean());

        assertEquals(403, call(putJson(Collections.singletonMap("days", 90)), auditor).getResponse().getStatus());
        assertEquals(403, call(get(PATH + "/preview").param("days", "90"), auditor).getResponse().getStatus());
        assertEquals(403, call(get(PATH), nobody).getResponse().getStatus());
        assertEquals(null, rows.get("retention.auditDays"));
    }

    @Test
    void 系统配置权限能改_返回同读取_记审计新旧值() throws Exception {
        assertTrue(ok(call(get(PATH), admin)).get("canEdit").asBoolean());

        MvcResult r = call(putJson(Collections.singletonMap("days", 90)), admin);
        JsonNode s = ok(r);
        assertEquals(90, s.get("days").asInt());
        assertEquals("page", s.get("source").asText());
        assertTrue(s.get("canEdit").asBoolean());
        assertEquals("审计保留天数：180 天（配置文件） → 90 天", r.getRequest().getAttribute(AuditLogInterceptor.ATTR_REMARK));
        assertEquals("修改审计保留天数", AuditActionResolver.actionName("PUT", PATH));
        assertTrue(AuditActionResolver.shouldAudit("PUT", PATH));
        assertTrue(AuditActionResolver.actionLabels().contains("修改审计保留天数"));

        MvcResult forever = call(putJson(Collections.singletonMap("days", 0)), admin);
        assertEquals(0, ok(forever).get("days").asInt());
        assertEquals("审计保留天数：90 天 → 永久保留", forever.getRequest().getAttribute(AuditLogInterceptor.ATTR_REMARK));

        MvcResult reset = call(putJson(Collections.singletonMap("reset", true)), admin);
        JsonNode back = ok(reset);
        assertEquals(180, back.get("days").asInt());
        assertEquals("config", back.get("source").asText());
        assertEquals("审计保留天数：永久保留 → 恢复按配置文件（180 天）", reset.getRequest().getAttribute(AuditLogInterceptor.ATTR_REMARK));
    }

    @Test
    void 天数校验() throws Exception {
        for (Object bad : new Object[]{29, 3651, -1, 30.5, "abc"}) {
            MockHttpServletResponse res = call(putJson(Collections.singletonMap("days", bad)), admin).getResponse();
            assertEquals(400, res.getStatus(), String.valueOf(bad));
            assertTrue(res.getContentAsString(StandardCharsets.UTF_8).contains(INVALID));
        }
        assertEquals(400, call(putJson(Collections.emptyMap()), admin).getResponse().getStatus());
        assertEquals(null, rows.get("retention.auditDays"));
        assertEquals(30, ok(call(putJson(Collections.singletonMap("days", 30)), admin)).get("days").asInt());
        assertEquals(3650, ok(call(putJson(Collections.singletonMap("days", 3650)), admin)).get("days").asInt());
    }

    @Test
    void 预览按给定天数统计_不删除() throws Exception {
        when(auditLogMapper.selectCount(any())).thenReturn(1234L);
        JsonNode p = ok(call(get(PATH + "/preview").param("days", "30"), admin));
        assertEquals(30, p.get("days").asInt());
        assertEquals(1234, p.get("wouldDelete").asLong());
        assertEquals(0, ok(call(get(PATH + "/preview").param("days", "0"), admin)).get("wouldDelete").asLong());
        for (String bad : new String[]{"29", "3651", "-1", "1.5", "x"}) {
            MockHttpServletResponse res = call(get(PATH + "/preview").param("days", bad), admin).getResponse();
            assertEquals(400, res.getStatus(), bad);
            assertTrue(res.getContentAsString(StandardCharsets.UTF_8).contains(INVALID), bad);
        }
        org.mockito.Mockito.verify(auditLogMapper, org.mockito.Mockito.never()).delete(any());
    }

    private MockHttpServletRequestBuilder putJson(Object body) throws Exception {
        return put(PATH).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
    }

    private MvcResult call(MockHttpServletRequestBuilder request, MockHttpSession session) throws Exception {
        return mvc.perform(request.session(session)).andReturn();
    }

    private JsonNode ok(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(200, result.getResponse().getStatus(), body);
        return json.readTree(body);
    }

    private static MockHttpSession session(Long id, String name) {
        MockHttpSession s = new MockHttpSession();
        s.setAttribute("authenticated", true);
        s.setAttribute("userId", id);
        s.setAttribute("user", name);
        return s;
    }
}
