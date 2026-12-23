package com.opsflow.service.impl;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.mapper.PipelineStepDefMapper;
import com.opsflow.dao.mapper.PipelineTemplateMapper;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.dao.model.PipelineStepDef;
import com.opsflow.service.reference.PipelineConfigReferenceChecker;
import com.opsflow.service.reference.ResourceDeletionGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 删除 Dockerfile / Deployment / Service 模版前，要检查步骤定义和流水线步骤参数的引用。
 */
@ExtendWith(MockitoExtension.class)
class PipelineTemplateServiceImplDeleteTest {

    @Mock
    private PipelineTemplateMapper pipelineTemplateMapper;

    @Mock
    private PipelineStepDefMapper pipelineStepDefMapper;

    @Mock
    private PipelineMapper pipelineMapper;

    @InjectMocks
    private PipelineTemplateServiceImpl service;

    @BeforeEach
    void wireDeletionGuard() {
        ReflectionTestUtils.setField(service, "deletionGuard", new ResourceDeletionGuard(
                Collections.singletonList(new PipelineConfigReferenceChecker(pipelineMapper, pipelineStepDefMapper))));
    }

    @Test
    void deleteIsRejectedWhileAStepDefUsesTheTemplate() {
        lenient().when(pipelineStepDefMapper.selectList(any())).thenReturn(Arrays.asList(
                stepDef(3L, "后端镜像制作", "{\"dockerfileTemplateId\":\"21\",\"dockerfileContent\":\"FROM x\"}"),
                stepDef(4L, "前端镜像制作", "{\"dockerfileTemplateId\":\"210\"}")));
        lenient().when(pipelineMapper.selectList(any())).thenReturn(Collections.emptyList());
        lenient().when(pipelineTemplateMapper.deleteById(21L)).thenReturn(1);

        BusinessException e = assertThrows(BusinessException.class, () -> service.delete(21L));

        assertTrue(e.getMessage().contains("后端镜像制作"), e.getMessage());
        assertFalse(e.getMessage().contains("前端镜像制作"), e.getMessage());
        verify(pipelineTemplateMapper, never()).deleteById(21L);
    }

    @Test
    void deleteIsRejectedWhileAPipelineStepOverridesToTheTemplate() {
        lenient().when(pipelineStepDefMapper.selectList(any())).thenReturn(Collections.emptyList());
        lenient().when(pipelineMapper.selectList(any())).thenReturn(Collections.singletonList(pipeline(5L, "frontend-cd",
                "[{\"stepTemplateId\":9,\"order\":1,\"parameters\":{\"serviceTemplateId\":\"30\"}}]")));
        lenient().when(pipelineTemplateMapper.deleteById(30L)).thenReturn(1);

        BusinessException e = assertThrows(BusinessException.class, () -> service.delete(30L));

        assertTrue(e.getMessage().contains("frontend-cd"), e.getMessage());
        verify(pipelineTemplateMapper, never()).deleteById(30L);
    }

    @Test
    void unreferencedTemplateCanBeDeleted() {
        lenient().when(pipelineStepDefMapper.selectList(any())).thenReturn(Collections.singletonList(
                stepDef(3L, "后端镜像制作", "{\"dockerfileTemplateId\":\"22\"}")));
        lenient().when(pipelineMapper.selectList(any())).thenReturn(Collections.emptyList());
        lenient().when(pipelineTemplateMapper.deleteById(21L)).thenReturn(1);

        assertTrue(service.delete(21L));
    }

    private static PipelineStepDef stepDef(Long id, String name, String contentConfig) {
        PipelineStepDef def = new PipelineStepDef();
        def.setId(id);
        def.setName(name);
        def.setContentConfig(contentConfig);
        return def;
    }

    private static Pipeline pipeline(Long id, String name, String stepsConfig) {
        Pipeline p = new Pipeline();
        p.setId(id);
        p.setName(name);
        p.setStepsConfig(stepsConfig);
        return p;
    }
}
