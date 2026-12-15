package com.opsflow.web.controller;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.ComponentMapper;
import com.opsflow.dao.mapper.PipelineViewMapper;
import com.opsflow.dao.mapper.ServiceMapper;
import com.opsflow.dao.model.Service;
import com.opsflow.service.reference.CoreDataReferenceChecker;
import com.opsflow.service.reference.ResourceDeletionGuard;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 删除组件前要检查服务的引用（服务关联的 Git 组件）。
 */
class ComponentControllerDeleteTest {

    private ComponentController controller;
    private ComponentMapper componentMapper;
    private ServiceMapper serviceMapper;

    @BeforeEach
    void setUp() {
        controller = MockInjector.inject(new ComponentController());
        componentMapper = MockInjector.field(controller, "componentMapper");
        serviceMapper = mock(ServiceMapper.class);
        lenient().when(componentMapper.deleteById(3L)).thenReturn(1);
        ReflectionTestUtils.setField(controller, "deletionGuard", new ResourceDeletionGuard(Collections.singletonList(
                new CoreDataReferenceChecker(mock(BuildJobMapper.class), mock(PipelineViewMapper.class), serviceMapper))));
    }

    @Test
    void deleteIsRejectedWhileServicesUseTheComponent() {
        lenient().when(serviceMapper.selectList(any())).thenReturn(Arrays.asList(service("order"), service("pay")));

        BusinessException e = assertThrows(BusinessException.class, () -> controller.deleteComponent(3L));

        assertTrue(e.getMessage().contains("order、pay"), e.getMessage());
        assertTrue(e.getMessage().contains("改为禁用"), e.getMessage());
        verify(componentMapper, never()).deleteById(3L);
    }

    @Test
    void unusedComponentCanBeDeleted() {
        lenient().when(serviceMapper.selectList(any())).thenReturn(Collections.emptyList());

        assertTrue(controller.deleteComponent(3L));
    }

    private static Service service(String name) {
        Service s = new Service();
        s.setName(name);
        return s;
    }
}
