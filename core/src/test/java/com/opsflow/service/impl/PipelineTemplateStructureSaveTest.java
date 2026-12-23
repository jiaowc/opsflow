package com.opsflow.service.impl;

import com.opsflow.api.dto.PipelineStepDefDTO;
import com.opsflow.api.dto.PipelineTemplateDTO;
import com.opsflow.api.dto.TemplateVariableCheckDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.PipelineStepDefMapper;
import com.opsflow.dao.mapper.PipelineTemplateMapper;
import com.opsflow.dao.model.PipelineStepDef;
import com.opsflow.dao.model.PipelineTemplate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 模版和步骤定义保存时，Deployment / Service 内容写错直接拒绝（硬错误），
 * 变量检查接口同样返回这些错误，前端据此拦下。
 */
@ExtendWith(MockitoExtension.class)
class PipelineTemplateStructureSaveTest {

    static final String BAD_DEPLOYMENT = "apiVersion: apps/v1\nkind: StatefulSet\nmetadata:\n  name: ${serviceName}\n";
    static final String GOOD_DEPLOYMENT = "apiVersion: apps/v1\nkind: Deployment\nmetadata:\n  name: ${serviceName}\n";
    static final String BAD_SERVICE = "apiVersion: v1\nkind: Service\nmetadata:\n  name: a\n spec: {}\n";

    @Mock
    private PipelineTemplateMapper pipelineTemplateMapper;

    @Mock
    private PipelineStepDefMapper pipelineStepDefMapper;

    @InjectMocks
    private PipelineTemplateServiceImpl templateService;

    @InjectMocks
    private PipelineStepDefServiceImpl stepDefService;

    private static PipelineTemplateDTO template(String type, String content) {
        PipelineTemplateDTO dto = new PipelineTemplateDTO();
        dto.setName("t");
        dto.setType(type);
        dto.setContent(content);
        dto.setServiceType("ClusterIP");
        dto.setBaseImage("nginx:1.30");
        return dto;
    }

    @Test
    void createTemplateWithBadYamlIsRejected() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> templateService.create(template("deployment", BAD_DEPLOYMENT)));
        assertTrue(e.getMessage().startsWith("Deployment 模版内容有误：第 2 行"), e.getMessage());
        verify(pipelineTemplateMapper, never()).insert(any(PipelineTemplate.class));
    }

    @Test
    void updateTemplateWithBadYamlIsRejected() {
        PipelineTemplate existing = new PipelineTemplate();
        existing.setId(3L);
        existing.setType("service");
        lenient().when(pipelineTemplateMapper.selectById(3L)).thenReturn(existing);

        BusinessException e = assertThrows(BusinessException.class,
                () -> templateService.update(3L, template(null, BAD_SERVICE)));
        assertTrue(e.getMessage().startsWith("Service 模版内容有误：第 5 行"), e.getMessage());
        verify(pipelineTemplateMapper, never()).updateById(any(PipelineTemplate.class));
    }

    @Test
    void createTemplateWithGoodYamlIsSaved() {
        assertDoesNotThrow(() -> templateService.create(template("deployment", GOOD_DEPLOYMENT)));
        verify(pipelineTemplateMapper).insert(any(PipelineTemplate.class));
    }

    @Test
    void checkVariablesReturnsStructureErrorsAsBlocking() {
        TemplateVariableCheckDTO result = templateService.checkVariables(template("deployment", BAD_DEPLOYMENT));
        assertFalse(result.isPassed());
        assertTrue(result.isBlocked());
        assertTrue(result.getIssues().isEmpty(), "变量写法本身没问题");
        assertEquals(1, result.getErrors().size());
        assertEquals(Integer.valueOf(2), result.getErrors().get(0).getLine());

        TemplateVariableCheckDTO ok = templateService.checkVariables(template("deployment", GOOD_DEPLOYMENT));
        assertTrue(ok.isPassed());
        assertFalse(ok.isBlocked());
        assertTrue(ok.getErrors().isEmpty());
    }

    private static PipelineStepDefDTO stepDef(Map<String, String> content) {
        PipelineStepDefDTO dto = new PipelineStepDefDTO();
        dto.setName("渲染");
        dto.setStepType("render_template");
        dto.setPhase("cd");
        dto.setContentConfig(content);
        return dto;
    }

    @Test
    void stepDefWithBadDeploymentOrServiceContentIsRejected() {
        Map<String, String> content = new HashMap<>();
        content.put("deploymentTemplateId", "2");
        content.put("deploymentTemplateContent", GOOD_DEPLOYMENT);
        content.put("serviceTemplateContent", BAD_SERVICE);
        BusinessException e = assertThrows(BusinessException.class, () -> stepDefService.create(stepDef(content)));
        assertTrue(e.getMessage().startsWith("Service 模版内容有误：第 5 行"), e.getMessage());
        verify(pipelineStepDefMapper, never()).insert(any(PipelineStepDef.class));

        content.put("serviceTemplateContent", "");
        content.put("deploymentTemplateContent", BAD_DEPLOYMENT);
        PipelineStepDef existing = new PipelineStepDef();
        existing.setId(9L);
        lenient().when(pipelineStepDefMapper.selectById(9L)).thenReturn(existing);
        e = assertThrows(BusinessException.class, () -> stepDefService.update(9L, stepDef(content)));
        assertTrue(e.getMessage().startsWith("Deployment 模版内容有误"), e.getMessage());
        verify(pipelineStepDefMapper, never()).updateById(any(PipelineStepDef.class));
    }

    @Test
    void dockerfileTemplateWithoutLeadingFromIsRejected() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> templateService.create(template("dockerfile", "WORKDIR /app\nFROM alpine:3.20\n")));
        assertTrue(e.getMessage().startsWith("Dockerfile 模版内容有误：第 1 行"), e.getMessage());
        verify(pipelineTemplateMapper, never()).insert(any(PipelineTemplate.class));

        TemplateVariableCheckDTO result = templateService.checkVariables(template("dockerfile", "RUN echo hi\n"));
        assertTrue(result.isBlocked());
        assertEquals(Integer.valueOf(1), result.getErrors().get(0).getLine());
    }

    @Test
    void stepDefWithBadDockerfileContentIsRejected() {
        Map<String, String> content = new HashMap<>();
        content.put("dockerfileTemplateId", "1");
        content.put("dockerfileContent", "RUN echo hi\n");
        PipelineStepDefDTO dto = stepDef(content);
        dto.setStepType("docker_build");
        dto.setPhase("ci");
        BusinessException e = assertThrows(BusinessException.class, () -> stepDefService.create(dto));
        assertTrue(e.getMessage().startsWith("Dockerfile 模版内容有误"), e.getMessage());
        verify(pipelineStepDefMapper, never()).insert(any(PipelineStepDef.class));
    }

    @Test
    void stepDefWithGoodContentIsSaved() {
        Map<String, String> content = new HashMap<>();
        content.put("deploymentTemplateId", "2");
        content.put("deploymentTemplateContent", GOOD_DEPLOYMENT);
        assertDoesNotThrow(() -> stepDefService.create(stepDef(content)));
        verify(pipelineStepDefMapper).insert(any(PipelineStepDef.class));
    }
}
