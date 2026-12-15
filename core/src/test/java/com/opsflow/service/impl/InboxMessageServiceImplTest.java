package com.opsflow.service.impl;

import com.opsflow.dao.mapper.InboxMessageMapper;
import com.opsflow.dao.model.InboxMessage;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 流水线结果站内信：点开直接到这次 Job 的详情（/pipeline?job=<id>），没有 Job id 时退回流水线页。
 */
class InboxMessageServiceImplTest {

    @Test
    void pipelineResultLinksToTheJobDetail() {
        InboxMessageMapper mapper = mock(InboxMessageMapper.class);
        InboxMessageServiceImpl service = new InboxMessageServiceImpl();
        ReflectionTestUtils.setField(service, "inboxMessageMapper", mapper);

        service.sendPipelineResult("alice", "❌ 发布失败：order → prod", "服务：order", " 100 ");
        service.sendPipelineResult("alice", "t", "c", null);

        ArgumentCaptor<InboxMessage> sent = ArgumentCaptor.forClass(InboxMessage.class);
        verify(mapper, times(2)).insert(sent.capture());
        assertEquals("/pipeline?job=100", sent.getAllValues().get(0).getLinkPath());
        assertEquals("/pipeline", sent.getAllValues().get(1).getLinkPath());
    }

    @Test
    @SuppressWarnings("unchecked")
    void removeAllOfDeletesByUsername() {
        InboxMessageMapper mapper = mock(InboxMessageMapper.class);
        InboxMessageServiceImpl service = new InboxMessageServiceImpl();
        ReflectionTestUtils.setField(service, "inboxMessageMapper", mapper);

        service.removeAllOf(" u1 ");
        service.removeAllOf(" ");

        ArgumentCaptor<Wrapper<InboxMessage>> where = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper, times(1)).delete(where.capture());
        String sql = where.getValue().getSqlSegment();
        assertTrue(sql.contains("username ="), sql);
        assertTrue(where.getValue().getCustomSqlSegment() != null);
        assertTrue(((com.baomidou.mybatisplus.core.conditions.AbstractWrapper<?, ?, ?>) where.getValue())
                .getParamNameValuePairs().containsValue("u1"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void renameRecipientMovesMessagesToTheNewName() {
        InboxMessageMapper mapper = mock(InboxMessageMapper.class);
        InboxMessageServiceImpl service = new InboxMessageServiceImpl();
        ReflectionTestUtils.setField(service, "inboxMessageMapper", mapper);

        service.renameRecipient("u1", "u2");

        ArgumentCaptor<Wrapper<InboxMessage>> update = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).update(isNull(), update.capture());
        com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<InboxMessage> w =
                (com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<InboxMessage>) update.getValue();
        String where = w.getSqlSegment();
        String set = w.getSqlSet();
        assertTrue(where.contains("username ="), where);
        assertTrue(set.contains("username="), set);
        assertTrue(w.getParamNameValuePairs().containsValue("u1"));
        assertTrue(w.getParamNameValuePairs().containsValue("u2"));
    }

    @Test
    void renameRecipientIgnoresBlankOrUnchangedNames() {
        InboxMessageMapper mapper = mock(InboxMessageMapper.class);
        InboxMessageServiceImpl service = new InboxMessageServiceImpl();
        ReflectionTestUtils.setField(service, "inboxMessageMapper", mapper);

        service.renameRecipient("u1", "u1");
        service.renameRecipient("u1", " ");
        service.renameRecipient(null, "u2");

        verifyNoInteractions(mapper);
        verify(mapper, never()).update(any(), any());
    }
}
