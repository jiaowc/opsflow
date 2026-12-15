package com.opsflow.service.impl;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.mapper.PipelineStepDefMapper;
import com.opsflow.dao.model.Pipeline;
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
 * 删除步骤定义前要检查流水线模版的引用，被引用时拒绝并列出模版名。
 */
@ExtendWith(MockitoExtension.class)
class PipelineStepDefServiceImplDeleteTest {

    @Mock
    private PipelineStepDefMapper pipelineStepDefMapper;

    @Mock
    private PipelineMapper pipelineMapper;

    @InjectMocks
    private PipelineStepDefServiceImpl service;

    @BeforeEach
    void wireDeletionGuard() {
        ReflectionTestUtils.setField(service, "deletionGuard", new ResourceDeletionGuard(
                Collections.singletonList(new PipelineConfigReferenceChecker(pipelineMapper, pipelineStepDefMapper))));
    }

    @Test
    void deleteIsRejectedWhileAPipelineReferencesTheStepDef() {
        lenient().when(pipelineMapper.selectList(any())).thenReturn(Arrays.asList(
                pipeline(3L, "backend-ci", "[{\"stepTemplateId\":5,\"order\":1}]"),
                // 12 里含有 "5" 以外的数字，不能被误判
                pipeline(4L, "lib-ci", "[{\"stepTemplateId\": 15, \"order\": 1}]"),
                // 停用的步骤同样算引用：以后重新启用时还会用到
                pipeline(6L, "frontend-ci", "[{\"stepTemplateId\":5,\"order\":1,\"enabled\":false}]")));
        lenient().when(pipelineStepDefMapper.deleteById(5L)).thenReturn(1);

        BusinessException e = assertThrows(BusinessException.class, () -> service.delete(5L));

        assertTrue(e.getMessage().contains("backend-ci"), e.getMessage());
        assertTrue(e.getMessage().contains("frontend-ci"), e.getMessage());
        assertFalse(e.getMessage().contains("lib-ci"), e.getMessage());
        verify(pipelineStepDefMapper, never()).deleteById(5L);
    }

    @Test
    void unreferencedStepDefCanBeDeleted() {
        lenient().when(pipelineMapper.selectList(any())).thenReturn(Arrays.asList(
                pipeline(4L, "lib-ci", "[{\"stepTemplateId\":15,\"order\":1}]"),
                pipeline(7L, "broken", "not json")));
        lenient().when(pipelineStepDefMapper.deleteById(5L)).thenReturn(1);

        assertTrue(service.delete(5L));
    }

    private static Pipeline pipeline(Long id, String name, String stepsConfig) {
        Pipeline p = new Pipeline();
        p.setId(id);
        p.setName(name);
        p.setStepsConfig(stepsConfig);
        return p;
    }
}
