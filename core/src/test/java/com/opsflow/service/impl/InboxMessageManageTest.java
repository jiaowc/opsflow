package com.opsflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.opsflow.api.dto.InboxMessageDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.InboxMessageMapper;
import com.opsflow.dao.model.InboxMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 「我的消息」页：分页筛选、批量标为已读、批量删除、清空已读，都只作用于当前用户自己的消息（inbox-management-api.md §2）。
 */
@SuppressWarnings("unchecked")
class InboxMessageManageTest {

    private InboxMessageMapper mapper;
    private InboxMessageServiceImpl service;

    @BeforeEach
    void setUp() {
        mapper = mock(InboxMessageMapper.class);
        service = new InboxMessageServiceImpl();
        ReflectionTestUtils.setField(service, "inboxMessageMapper", mapper);
    }

    private static String sql(Wrapper<InboxMessage> w) {
        return w.getSqlSegment();
    }

    private static Collection<Object> params(Wrapper<InboxMessage> w) {
        return ((AbstractWrapper<?, ?, ?>) w).getParamNameValuePairs().values();
    }

    private static InboxMessage msg(long id) {
        InboxMessage m = new InboxMessage();
        m.setId(id);
        m.setUsername("alice");
        m.setTitle("t" + id);
        m.setReadFlag(0);
        return m;
    }

    @Test
    void pageFiltersOwnMessagesAndOrdersNewestFirst() {
        // 计数和查列表可能共用同一个条件对象，要在计数调用的当时记下 SQL
        String[] countSql = new String[1];
        when(mapper.selectCount(any())).thenAnswer(inv -> {
            countSql[0] = ((Wrapper<InboxMessage>) inv.getArgument(0)).getCustomSqlSegment();
            return 45L;
        });
        when(mapper.selectList(any())).thenReturn(Arrays.asList(msg(9), msg(8)));

        Map<String, Object> r = service.pageMine(" alice ", 3, 20, 0, "pipeline", " 发布失败 ");

        assertEquals(45L, r.get("total"));
        assertEquals(3, r.get("page"));
        assertEquals(20, r.get("size"));
        List<InboxMessageDTO> records = (List<InboxMessageDTO>) r.get("records");
        assertEquals(2, records.size());
        assertEquals(9L, records.get(0).getId());
        assertTrue(records.get(0).getActionable(), "未读的 actionable 仍为 true");

        ArgumentCaptor<Wrapper<InboxMessage>> list = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectList(list.capture());
        String s = sql(list.getValue());
        assertTrue(s.contains("username ="), s);
        assertTrue(s.contains("read_flag ="), s);
        assertTrue(s.contains("msg_type ="), s);
        assertTrue(s.contains("title LIKE") && s.contains("content LIKE"), "标题或内容包含: " + s);
        assertTrue(s.contains("ORDER BY create_time DESC,id DESC"), s);
        Collection<Object> p = params(list.getValue());
        assertTrue(p.contains("alice") && p.contains(0) && p.contains("pipeline") && p.contains("%发布失败%"), p.toString());
        assertTrue(list.getValue().getCustomSqlSegment().contains("LIMIT 40, 20"), list.getValue().getCustomSqlSegment());

        assertTrue(countSql[0].contains("username ="), countSql[0]);
        assertFalse(countSql[0].contains("LIMIT") || countSql[0].contains("ORDER BY"), "计数不带分页和排序: " + countSql[0]);
    }

    @Test
    void pageDefaultsAndLimits() {
        when(mapper.selectCount(any())).thenReturn(0L);
        when(mapper.selectList(any())).thenReturn(Collections.emptyList());

        Map<String, Object> r = service.pageMine("alice", null, null, null, " ", "");
        assertEquals(1, r.get("page"));
        assertEquals(20, r.get("size"));
        ArgumentCaptor<Wrapper<InboxMessage>> list = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectList(list.capture());
        String s = sql(list.getValue());
        assertFalse(s.contains("read_flag") || s.contains("msg_type") || s.contains("LIKE"), "空条件不过滤: " + s);

        Map<String, Object> big = service.pageMine("alice", 0, 500, null, null, null);
        assertEquals(1, big.get("page"));
        assertEquals(100, big.get("size"));
        assertEquals(20, service.pageMine("alice", 1, 0, null, null, null).get("size"));
    }

    @Test
    void pageRejectsBadReadFlagAndLongKeyword() {
        assertEquals("readFlag 只能是 0 或 1",
                assertThrows(BusinessException.class, () -> service.pageMine("alice", 1, 20, 2, null, null)).getMessage());
        String longKeyword = String.join("", Collections.nCopies(51, "字"));
        assertEquals("关键字最多 50 个字",
                assertThrows(BusinessException.class, () -> service.pageMine("alice", 1, 20, null, null, longKeyword)).getMessage());
        verify(mapper, never()).selectList(any());
    }

    @Test
    void markReadOnlyTouchesOwnUnreadMessages() {
        when(mapper.update(isNull(), any())).thenReturn(2);

        assertEquals(2, service.markReadByIds(" alice ", Arrays.asList(3L, 4L, 3L, null)));

        ArgumentCaptor<Wrapper<InboxMessage>> w = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).update(isNull(), w.capture());
        String s = sql(w.getValue());
        assertTrue(s.contains("username =") && s.contains("read_flag =") && s.contains("id IN"), s);
        Collection<Object> p = params(w.getValue());
        assertTrue(p.contains("alice") && p.contains(3L) && p.contains(4L), p.toString());
        assertEquals(2, p.stream().filter(v -> v instanceof Long).count(), "重复和 null 的 id 去掉: " + p);
    }

    @Test
    void deleteOnlyOwnMessages() {
        when(mapper.delete(any())).thenReturn(1);

        assertEquals(1, service.deleteByIds("alice", Arrays.asList(5L, 6L)));

        ArgumentCaptor<Wrapper<InboxMessage>> w = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).delete(w.capture());
        String s = sql(w.getValue());
        assertTrue(s.contains("username =") && s.contains("id IN"), s);
        assertFalse(s.contains("read_flag"), "未读的也能删: " + s);
        assertTrue(params(w.getValue()).contains("alice"));
    }

    @Test
    void idsAreRequiredAndCapped() {
        assertEquals("请选择消息",
                assertThrows(BusinessException.class, () -> service.markReadByIds("alice", null)).getMessage());
        assertEquals("请选择消息",
                assertThrows(BusinessException.class, () -> service.deleteByIds("alice", Arrays.asList((Long) null))).getMessage());
        List<Long> many = new ArrayList<>();
        for (long i = 1; i <= 201; i++) {
            many.add(i);
        }
        assertEquals("一次最多选择 200 条消息",
                assertThrows(BusinessException.class, () -> service.deleteByIds("alice", many)).getMessage());
        verify(mapper, never()).delete(any());
        verify(mapper, never()).update(any(), any());
        many.remove(200);
        service.deleteByIds("alice", many);
        verify(mapper).delete(any());
    }

    @Test
    void clearReadDeletesOwnReadMessagesOnly() {
        when(mapper.delete(any())).thenReturn(37);

        assertEquals(37, service.clearRead("alice"));

        ArgumentCaptor<Wrapper<InboxMessage>> w = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).delete(w.capture());
        String s = sql(w.getValue());
        assertTrue(s.contains("username =") && s.contains("read_flag ="), s);
        Collection<Object> p = params(w.getValue());
        assertTrue(p.contains("alice") && p.contains(1), p.toString());
    }

    @Test
    void blankUserDoesNothing() {
        assertEquals(0, service.clearRead(" "));
        assertEquals(0L, service.pageMine(null, 1, 20, null, null, null).get("total"));
        verify(mapper, never()).delete(any());
        verify(mapper, never()).selectList(any());
    }
}
