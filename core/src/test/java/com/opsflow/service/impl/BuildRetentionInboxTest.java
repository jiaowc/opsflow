package com.opsflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.opsflow.dao.mapper.AuditLogMapper;
import com.opsflow.dao.mapper.BuildJobMapper;
import com.opsflow.dao.mapper.BuildJobStageMapper;
import com.opsflow.dao.mapper.InboxMessageMapper;
import com.opsflow.dao.model.InboxMessage;
import com.opsflow.integration.pipeline.StageLogStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 保留策略清理已读站内信：只删标为已读超过 inbox-read-days 天的，未读不删，0 不清理，预览只计数 */
@SuppressWarnings("unchecked")
class BuildRetentionInboxTest {

    private final InboxMessageMapper inboxMapper = mock(InboxMessageMapper.class);
    private final BuildRetentionServiceImpl retention = new BuildRetentionServiceImpl();

    @BeforeEach
    void setUp() {
        AuditLogMapper auditLogMapper = mock(AuditLogMapper.class);
        ReflectionTestUtils.setField(retention, "buildJobMapper", mock(BuildJobMapper.class));
        ReflectionTestUtils.setField(retention, "buildJobStageMapper", mock(BuildJobStageMapper.class));
        ReflectionTestUtils.setField(retention, "stageLogStore", mock(StageLogStore.class));
        ReflectionTestUtils.setField(retention, "auditLogMapper", auditLogMapper);
        ReflectionTestUtils.setField(retention, "auditRetentionService",
                AuditRetentionServiceImplTestAccess.service(new HashMap<>(), auditLogMapper, 0));
        ReflectionTestUtils.setField(retention, "inboxMessageMapper", inboxMapper);
        ReflectionTestUtils.setField(retention, "enabled", true);
        // 构建日志、构建记录、审计不在这里测
        ReflectionTestUtils.setField(retention, "logDays", 0);
        ReflectionTestUtils.setField(retention, "recordDays", 0);
        ReflectionTestUtils.setField(retention, "inboxReadDays", 180);
    }

    private static List<InboxMessage> ids(long from, int count) {
        List<InboxMessage> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            InboxMessage m = new InboxMessage();
            m.setId(from + i);
            list.add(m);
        }
        return list;
    }

    private static void assertReadAndOld(Wrapper<InboxMessage> w) {
        String sql = w.getSqlSegment();
        assertTrue(sql.contains("read_flag =") && sql.contains("update_time <"), sql);
        Collection<Object> p = ((AbstractWrapper<?, ?, ?>) w).getParamNameValuePairs().values();
        assertTrue(p.contains(1), "只删已读: " + p);
        LocalDateTime cutoff = (LocalDateTime) p.stream().filter(v -> v instanceof LocalDateTime).findFirst().orElse(null);
        LocalDateTime expected = LocalDateTime.now().minusDays(180);
        assertTrue(cutoff != null && Math.abs(java.time.Duration.between(cutoff, expected).getSeconds()) < 60,
                "按 180 天前算: " + cutoff);
    }

    @Test
    void deletesOldReadMessagesInBatches() {
        when(inboxMapper.selectList(any())).thenReturn(ids(1, 500), ids(501, 3));
        when(inboxMapper.deleteBatchIds(anyCollection())).thenReturn(500, 3);

        Map<String, Object> r = retention.runCleanup(false);

        assertEquals(180, r.get("inboxReadDays"));
        assertEquals(503, r.get("deletedInboxMessages"));
        ArgumentCaptor<Wrapper<InboxMessage>> w = ArgumentCaptor.forClass(Wrapper.class);
        verify(inboxMapper, times(2)).selectList(w.capture());
        assertReadAndOld(w.getValue());
        assertTrue(w.getValue().getCustomSqlSegment().contains("LIMIT 500"), w.getValue().getCustomSqlSegment());
        ArgumentCaptor<Collection<Long>> deleted = ArgumentCaptor.forClass(Collection.class);
        verify(inboxMapper, times(2)).deleteBatchIds(deleted.capture());
        assertEquals(500, deleted.getAllValues().get(0).size());
        assertTrue(deleted.getAllValues().get(1).contains(503L));
    }

    @Test
    void stopsWhenNothingLeft() {
        when(inboxMapper.selectList(any())).thenReturn(Collections.emptyList());

        assertEquals(0, retention.runCleanup(false).get("deletedInboxMessages"));
        verify(inboxMapper, never()).deleteBatchIds(anyCollection());
    }

    @Test
    void dryRunOnlyCounts() {
        when(inboxMapper.selectCount(any())).thenReturn(42L);

        Map<String, Object> r = retention.runCleanup(true);

        assertEquals(42, r.get("deletedInboxMessages"));
        ArgumentCaptor<Wrapper<InboxMessage>> w = ArgumentCaptor.forClass(Wrapper.class);
        verify(inboxMapper).selectCount(w.capture());
        assertReadAndOld(w.getValue());
        verify(inboxMapper, never()).deleteBatchIds(anyCollection());
        verify(inboxMapper, never()).delete(any());
    }

    @Test
    void zeroOrNegativeDaysKeepsEverything() {
        ReflectionTestUtils.setField(retention, "inboxReadDays", 0);
        Map<String, Object> r = retention.runCleanup(false);
        assertEquals(0, r.get("inboxReadDays"));
        assertEquals(0, r.get("deletedInboxMessages"));

        ReflectionTestUtils.setField(retention, "inboxReadDays", -1);
        retention.scheduledCleanup();
        verifyNoInteractions(inboxMapper);
    }
}
