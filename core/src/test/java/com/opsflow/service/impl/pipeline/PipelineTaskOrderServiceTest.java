package com.opsflow.service.impl.pipeline;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.exception.NotFoundException;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.PipelineTaskOrderMapper;
import com.opsflow.dao.model.PipelineTaskOrder;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 工作视图拖动调整任务顺序：每人一份，拖动时把当前看到的整份顺序写入；
 * 往下拖放在目标之后、往上拖放在目标之前（与视图标签页拖动一致）。
 */
class PipelineTaskOrderServiceTest {

    private PipelineTaskOrderService service;
    private BuildJobMapper buildJobMapper;
    private PipelineTaskOrderMapper taskOrderMapper;
    private PipelineJobQueryService queryService;
    private PipelineJobSupport support;

    @BeforeEach
    void setUp() {
        service = MockInjector.inject(new PipelineTaskOrderService());
        buildJobMapper = MockInjector.field(service, "buildJobMapper");
        taskOrderMapper = MockInjector.field(service, "taskOrderMapper");
        queryService = MockInjector.field(service, "queryService");
        support = MockInjector.field(service, "support");
        when(support.getCurrentUserId()).thenReturn(7L);
        when(queryService.resolveListScope(null, null))
                .thenReturn(new PipelineJobQueryService.ListScope(null, null, null));
        // 当前看到的顺序：40（最新创建）、30、20、10
        when(buildJobMapper.selectPipelineTaskAnchorsOrdered(isNull(), isNull(), isNull(), isNull(), eq(7L)))
                .thenReturn(Arrays.asList(40L, 30L, 20L, 10L));
    }

    private List<Long> savedOrder() {
        ArgumentCaptor<PipelineTaskOrder> rows = ArgumentCaptor.forClass(PipelineTaskOrder.class);
        verify(taskOrderMapper, times(4)).insert(rows.capture());
        for (int i = 0; i < rows.getAllValues().size(); i++) {
            PipelineTaskOrder row = rows.getAllValues().get(i);
            assertEquals(7L, row.getUserId());
            assertEquals(i + 1, row.getSortOrder());
        }
        return rows.getAllValues().stream().map(PipelineTaskOrder::getAnchorJobId).collect(Collectors.toList());
    }

    @Test
    void dragDownPutsTaskAfterTarget() {
        service.move(40L, 20L);

        verify(taskOrderMapper).delete(any(Wrapper.class));
        assertEquals(Arrays.asList(30L, 20L, 40L, 10L), savedOrder());
    }

    @Test
    void dragUpPutsTaskBeforeTarget() {
        service.move(10L, 30L);

        assertEquals(Arrays.asList(40L, 10L, 30L, 20L), savedOrder());
    }

    @Test
    void droppingOnItselfChangesNothing() {
        service.move(30L, 30L);

        verify(taskOrderMapper, never()).delete(any(Wrapper.class));
        verify(taskOrderMapper, never()).insert(any(PipelineTaskOrder.class));
    }

    @Test
    void taskOutsideWhatTheUserCanSeeIsRejected() {
        assertThrows(NotFoundException.class, () -> service.move(99L, 30L));
        assertThrows(NotFoundException.class, () -> service.move(30L, 99L));
        verify(taskOrderMapper, never()).insert(any(PipelineTaskOrder.class));
    }

    @Test
    void userWhoSeesNothingCannotMove() {
        when(queryService.resolveListScope(null, null)).thenReturn(null);

        assertThrows(NotFoundException.class, () -> service.move(40L, 30L));
        verify(buildJobMapper, never()).selectPipelineTaskAnchorsOrdered(any(), any(), any(), any(), anyLong());
    }

    @Test
    void missingParametersOrLoginAreRejected() {
        assertThrows(BusinessException.class, () -> service.move(null, 30L));
        when(support.getCurrentUserId()).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.move(40L, 30L));
    }

    @Test
    void forgetTasksIgnoresEmptyInput() {
        service.forgetTasks(Collections.emptyList());
        verify(taskOrderMapper, never()).delete(any(Wrapper.class));

        service.forgetTasks(Collections.singletonList(40L));
        verify(taskOrderMapper).delete(any(Wrapper.class));
    }
}
