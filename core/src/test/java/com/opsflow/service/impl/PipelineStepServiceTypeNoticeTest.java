package com.opsflow.service.impl;

import com.opsflow.api.dto.PipelineStepDTO;
import com.opsflow.api.dto.PipelineTemplateDTO;
import com.opsflow.dao.mapper.PipelineStepDefMapper;
import com.opsflow.dao.model.PipelineStepDef;
import com.opsflow.service.PipelineTemplateService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;

/**
 * Service 类型以 Service 模版的「服务类型」为准：步骤里写的 serviceType 和模版不同时照旧按模版渲染，
 * 但要留下提示（以前悄悄盖掉，用户看不出为什么设了 NodePort 不生效）。
 */
@ExtendWith(MockitoExtension.class)
class PipelineStepServiceTypeNoticeTest {

    /** 和 PipelineTemplateRenderer.SERVICE_TYPE_NOTICE_PARAM 一致 */
    private static final String NOTICE = "serviceTypeNotice";

    @Mock
    private PipelineStepDefMapper pipelineStepDefMapper;

    @Mock
    private PipelineTemplateService pipelineTemplateService;

    @InjectMocks
    private PipelineStepResolveServiceImpl service;

    @BeforeEach
    void setUp() {
        PipelineTemplateDTO serviceTemplate = new PipelineTemplateDTO();
        serviceTemplate.setId(31L);
        serviceTemplate.setName("后端 Service");
        serviceTemplate.setContent("kind: Service\nspec:\n  type: ${serviceType}\n");
        serviceTemplate.setServiceType("ClusterIP");
        lenient().when(pipelineTemplateService.getById(31L)).thenReturn(serviceTemplate);
    }

    private Map<String, String> resolve(String contentConfig, Map<String, String> overrides) {
        PipelineStepDef render = new PipelineStepDef();
        render.setId(9L);
        render.setName("渲染模版");
        render.setStepType("render_template");
        render.setContentConfig(contentConfig);
        lenient().when(pipelineStepDefMapper.selectById(9L)).thenReturn(render);
        PipelineStepDTO ref = new PipelineStepDTO();
        ref.setOrder(1);
        ref.setStepTemplateId(9L);
        ref.setParameters(overrides);
        return service.resolveSteps(Collections.singletonList(ref)).get(0).getParameters();
    }

    @Test
    void stepServiceTypeDifferentFromTemplateStillUsesTemplateButLeavesNotice() {
        Map<String, String> params = resolve("{\"serviceTemplateId\":\"31\",\"serviceType\":\"NodePort\"}", null);

        assertEquals("ClusterIP", params.get("serviceType"));
        String notice = params.get(NOTICE);
        assertTrue(notice != null && notice.contains("NodePort") && notice.contains("ClusterIP")
                && notice.contains("后端 Service"), String.valueOf(notice));
    }

    @Test
    void pipelineOverrideDifferentFromTemplateLeavesNoticeToo() {
        Map<String, String> overrides = new HashMap<>();
        overrides.put("serviceType", "LoadBalancer");
        Map<String, String> params = resolve("{\"serviceTemplateId\":\"31\",\"serviceType\":\"ClusterIP\"}", overrides);

        assertEquals("ClusterIP", params.get("serviceType"));
        assertTrue(String.valueOf(params.get(NOTICE)).contains("LoadBalancer"), String.valueOf(params.get(NOTICE)));
    }

    @Test
    void sameOrMissingServiceTypeHasNoNotice() {
        assertFalse(resolve("{\"serviceTemplateId\":\"31\",\"serviceType\":\"ClusterIP\"}", null).containsKey(NOTICE));
        assertFalse(resolve("{\"serviceTemplateId\":\"31\"}", null).containsKey(NOTICE));
    }

    @Test
    void noticeWrittenByCallerIsNotTrusted() {
        Map<String, String> overrides = new HashMap<>();
        overrides.put(NOTICE, "伪造的提示");
        assertFalse(resolve("{\"serviceTemplateId\":\"31\",\"serviceType\":\"ClusterIP\"}", overrides).containsKey(NOTICE));
    }
}
