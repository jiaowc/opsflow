package com.opsflow.web.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.dao.model.AuditLog;
import com.opsflow.service.AuditLogService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 审计日志的客户端 IP 只在请求来自可信代理时才看转发头（BP-13）：
 * 直连的客户端带 X-Forwarded-For / X-Real-IP 伪造不了自己的地址；经过可信代理时取最右边第一个不可信的地址。
 */
class AuditClientIpTest {

    /** 修复后新增的组件；这里按类名反射创建，修复前没有这个类时测试也能编译 */
    private static final String RESOLVER = "com.opsflow.web.security.ClientIpResolver";

    private final AuditLogService service = mock(AuditLogService.class);
    private final AuditLogInterceptor interceptor = new AuditLogInterceptor();
    private final Object resolver = newResolver();

    AuditClientIpTest() {
        ReflectionTestUtils.setField(interceptor, "auditLogService", service);
        ReflectionTestUtils.setField(interceptor, "objectMapper", new ObjectMapper());
        if (resolver != null) {
            ReflectionTestUtils.setField(interceptor, "clientIpResolver", resolver);
        }
    }

    @Test
    void 直连的公网客户端伪造XFF_记录真实连接地址() {
        assertEquals("8.8.8.8", clientIp("8.8.8.8", "1.2.3.4", null));
    }

    @Test
    void 直连的公网客户端伪造X_Real_IP_记录真实连接地址() {
        assertEquals("8.8.8.8", clientIp("8.8.8.8", null, "1.2.3.4"));
    }

    @Test
    void 经过内网代理_取XFF最右边第一个不可信的地址() {
        // 1.2.3.4 是客户端自己塞的，9.9.9.9 是代理看到的真实来源
        assertEquals("9.9.9.9", clientIp("10.0.0.5", "1.2.3.4, 9.9.9.9", null));
    }

    @Test
    void 经过多层内网代理_跳过可信地址() {
        assertEquals("1.2.3.4", clientIp("10.0.0.5", "1.2.3.4, 192.168.1.2", null));
    }

    @Test
    void 经过本机代理_没有XFF时用X_Real_IP() {
        assertEquals("1.2.3.4", clientIp("127.0.0.1", null, "1.2.3.4"));
    }

    @Test
    void 可信代理配置为空_只看连接地址() {
        setTrustedProxies("");
        assertEquals("10.0.0.5", clientIp("10.0.0.5", "1.2.3.4", "5.6.7.8"));
    }

    private String clientIp(String remoteAddr, String xff, String realIp) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/user/create");
        request.setRemoteAddr(remoteAddr);
        if (xff != null) {
            request.addHeader("X-Forwarded-For", xff);
        }
        if (realIp != null) {
            request.addHeader("X-Real-IP", realIp);
        }
        clearInvocations(service);
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(request, response, null));
        interceptor.afterCompletion(request, response, null, null);
        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(service).record(captor.capture());
        return captor.getValue().getClientIp();
    }

    private void setTrustedProxies(String csv) {
        if (resolver == null) {
            return;
        }
        Method setter = ReflectionUtils.findMethod(resolver.getClass(), "setTrustedProxies", String.class);
        ReflectionUtils.invokeMethod(setter, resolver, csv);
    }

    private static Object newResolver() {
        try {
            return Class.forName(RESOLVER).getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }
}
