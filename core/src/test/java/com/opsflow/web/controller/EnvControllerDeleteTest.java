package com.opsflow.web.controller;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.mapper.PipelineViewMapper;
import com.opsflow.service.reference.CoreDataReferenceChecker;
import com.opsflow.service.reference.ResourceDeletionGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 删除环境前要检查流水线视图和流水线任务的引用。
 */
@ExtendWith(MockitoExtension.class)
class EnvControllerDeleteTest {

    @Mock
    private EnvMapper envMapper;

    @Mock
    private PipelineViewMapper pipelineViewMapper;

    @Mock
    private BuildJobMapper buildJobMapper;

    @InjectMocks
    private EnvController controller;

    @BeforeEach
    void wireDeletionGuard() {
        ReflectionTestUtils.setField(controller, "deletionGuard", new ResourceDeletionGuard(
                Collections.singletonList(new CoreDataReferenceChecker(buildJobMapper, pipelineViewMapper, mock(com.opsflow.dao.mapper.ServiceMapper.class)))));
    }

    @Test
    void deleteIsRejectedWhileViewsOrJobsUseTheEnv() {
        lenient().when(pipelineViewMapper.selectCount(any())).thenReturn(1L);
        lenient().when(buildJobMapper.selectCount(any())).thenReturn(3L);
        lenient().when(envMapper.deleteById(5L)).thenReturn(1);

        BusinessException e = assertThrows(BusinessException.class, () -> controller.deleteEnv(5L));

        assertTrue(e.getMessage().contains("1 个流水线视图"), e.getMessage());
        assertTrue(e.getMessage().contains("3 条流水线构建记录"), e.getMessage());
        assertTrue(e.getMessage().contains("改为禁用"), e.getMessage());
        verify(envMapper, never()).deleteById(5L);
    }

    @Test
    void unusedEnvCanBeDeleted() {
        lenient().when(pipelineViewMapper.selectCount(any())).thenReturn(0L);
        lenient().when(buildJobMapper.selectCount(any())).thenReturn(0L);
        lenient().when(envMapper.deleteById(5L)).thenReturn(1);

        assertTrue(controller.deleteEnv(5L));
    }
}
