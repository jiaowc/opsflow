package com.opsflow.web.controller;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.PipelineViewMapper;
import com.opsflow.dao.mapper.ServiceMapper;
import com.opsflow.service.reference.CoreDataReferenceChecker;
import com.opsflow.service.reference.ResourceDeletionGuard;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
 * 删除服务前要检查流水线构建记录（含历史记录）的引用。
 */
class ServiceControllerDeleteTest {

    private ServiceController controller;
    private ServiceMapper serviceMapper;
    private BuildJobMapper buildJobMapper;

    @BeforeEach
    void setUp() {
        controller = MockInjector.inject(new ServiceController());
        serviceMapper = MockInjector.field(controller, "serviceMapper");
        buildJobMapper = mock(BuildJobMapper.class);
        lenient().when(serviceMapper.deleteById(5L)).thenReturn(1);
        ReflectionTestUtils.setField(controller, "deletionGuard", new ResourceDeletionGuard(Collections.singletonList(
                new CoreDataReferenceChecker(buildJobMapper, mock(PipelineViewMapper.class), serviceMapper))));
    }

    @Test
    void deleteIsRejectedWhileBuildJobsReferenceTheService() {
        lenient().when(buildJobMapper.selectCount(any())).thenReturn(4L);

        BusinessException e = assertThrows(BusinessException.class, () -> controller.deleteService(5L));

        assertTrue(e.getMessage().contains("4 条流水线构建记录"), e.getMessage());
        assertTrue(e.getMessage().contains("改为禁用"), e.getMessage());
        verify(serviceMapper, never()).deleteById(5L);
    }

    @Test
    void serviceWithoutJobsCanBeDeleted() {
        lenient().when(buildJobMapper.selectCount(any())).thenReturn(0L);

        assertTrue(controller.deleteService(5L));
    }
}
