package com.opsflow.web.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.dao.model.AuditLog;
import com.opsflow.service.AuditLogService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** 业务代码可以通过请求属性给审计摘要加一段备注（如「【发起人自审】」），备注写在摘要最前面 */
class AuditRemarkTest {

    /** 与 AuditLogInterceptor.ATTR_REMARK 相同；这里写字面值，扩展点加上之前测试也能编译 */
    private static final String ATTR_REMARK = AuditLogInterceptor.class.getName() + ".remark";

    private final AuditLogService service = mock(AuditLogService.class);
    private final AuditLogInterceptor interceptor = new AuditLogInterceptor();

    AuditRemarkTest() {
        ReflectionTestUtils.setField(interceptor, "auditLogService", service);
        ReflectionTestUtils.setField(interceptor, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(interceptor, "clientIpResolver", new com.opsflow.web.security.ClientIpResolver());
    }

    @Test
    void 有备注时写在摘要最前面() {
        MockHttpServletRequest request = request("/api/approval/records/12/approve",
                Collections.singletonMap("comment", "同意"));
        request.setAttribute(ATTR_REMARK, "【发起人自审】");
        assertEquals("【发起人自审】 {\"comment\":\"同意\"}", run(request).getRequestSummary());
    }

    @Test
    void 没有请求体时摘要就是备注() {
        MockHttpServletRequest request = request("/api/approval/records/12/approve", null);
        request.setAttribute(ATTR_REMARK, "【发起人自审】");
        assertEquals("【发起人自审】", run(request).getRequestSummary());
    }

    @Test
    void 只记路径的模块也写备注() {
        MockHttpServletRequest request = request("/api/system/sso/demo/test", Collections.singletonMap("secret", "s"));
        request.setAttribute(ATTR_REMARK, "备注");
        assertEquals("备注", run(request).getRequestSummary());
    }

    @Test
    void 加上备注后仍不超过摘要长度上限() {
        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 3000; i++) {
            longText.append('x');
        }
        MockHttpServletRequest request = request("/api/approval/records/12/approve",
                Collections.singletonMap("comment", longText.toString()));
        request.setAttribute(ATTR_REMARK, "【发起人自审】");
        String summary = run(request).getRequestSummary();
        assertEquals(2000, summary.length());
        assertTrue(summary.startsWith("【发起人自审】 {"));
    }

    @Test
    void 没有备注时摘要和原来一样() {
        MockHttpServletRequest request = request("/api/approval/records/12/approve",
                Collections.singletonMap("comment", "同意"));
        assertEquals("{\"comment\":\"同意\"}", run(request).getRequestSummary());
        assertNull(run(request("/api/approval/records/12/approve", null)).getRequestSummary());
    }

    private AuditLog run(MockHttpServletRequest request) {
        org.mockito.Mockito.clearInvocations(service);
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(request, response, null));
        interceptor.afterCompletion(request, response, null, null);
        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(service).record(captor.capture());
        return captor.getValue();
    }

    private static MockHttpServletRequest request(String path, Object body) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        if (body != null) {
            request.setAttribute(AuditRequestBodyAdvice.ATTR_BODY, body);
        }
        return request;
    }
}
