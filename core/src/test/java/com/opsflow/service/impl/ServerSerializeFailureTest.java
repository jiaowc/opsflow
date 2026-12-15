package com.opsflow.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.api.dto.CredentialDTO;
import com.opsflow.dao.model.Component;
import com.opsflow.dao.model.Credential;
import com.opsflow.web.controller.ComponentController;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

/**
 * 服务端把自己组装好的数据序列化成 JSON 失败，是服务端故障，应抛 IllegalStateException（全局处理成 500），
 * 不能包成 BusinessException 返回 400（那会让调用方以为是自己传错了）。
 */
class ServerSerializeFailureTest {

    /** 读照常、写一律失败的 ObjectMapper */
    static ObjectMapper failingWriter() throws JsonProcessingException {
        ObjectMapper mapper = spy(new ObjectMapper());
        doThrow(new JsonProcessingException("boom") { }).when(mapper).writeValueAsString(any());
        return mapper;
    }

    @Test
    void stepDefContentSerializeFailureIsServerError() throws Exception {
        PipelineStepDefServiceImpl service = new PipelineStepDefServiceImpl();
        ReflectionTestUtils.setField(service, "objectMapper", failingWriter());
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> ReflectionTestUtils.invokeMethod(service, "serializeContent", Collections.singletonMap("k", "v")));
        assertTrue(e.getCause() instanceof JsonProcessingException, "要带上原始异常: " + e.getCause());
    }

    @Test
    void credentialConfigSerializeFailureIsServerError() throws Exception {
        CredentialServiceImpl service = new CredentialServiceImpl();
        ReflectionTestUtils.setField(service, "objectMapper", failingWriter());
        Credential credential = new Credential();
        CredentialDTO request = new CredentialDTO();
        request.setName("k8s");
        request.setCredentialType("token");
        Map<String, String> config = new HashMap<>();
        config.put("token", "t-value");
        request.setConfigData(config);
        assertThrows(IllegalStateException.class,
                () -> ReflectionTestUtils.invokeMethod(service, "applyFields", credential, request, true));
    }

    @Test
    void componentAuthConfigSerializeFailureIsServerError() throws Exception {
        ComponentController controller = new ComponentController();
        ReflectionTestUtils.setField(controller, "objectMapper", failingWriter());
        Component component = new Component();
        component.setAuthType("token");
        component.setAuthConfig("{\"token\":\"t-value\"}");
        assertThrows(IllegalStateException.class,
                () -> ReflectionTestUtils.invokeMethod(controller, "validateManualAuthConfig", component));
    }

    /** 对照：认证配置本身不是合法 JSON（调用方/库里数据的问题）仍是 400 */
    @Test
    void componentAuthConfigParseFailureStaysBusinessError() {
        ComponentController controller = new ComponentController();
        Component component = new Component();
        component.setAuthType("token");
        component.setAuthConfig("{bad");
        assertThrows(com.opsflow.common.exception.BusinessException.class,
                () -> ReflectionTestUtils.invokeMethod(controller, "validateManualAuthConfig", component));
    }
}
