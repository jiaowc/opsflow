package com.opsflow.web.controller;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.service.InboxMessageService;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 「我的消息」页接口：用户名一律取会话，返回格式见 inbox-management-api.md §2 */
class InboxMessageControllerManageTest {

    private InboxMessageController controller;
    private InboxMessageService service;
    private MockHttpSession session;

    @BeforeEach
    void setUp() {
        controller = MockInjector.inject(new InboxMessageController());
        service = MockInjector.field(controller, "inboxMessageService");
        session = new MockHttpSession();
        session.setAttribute("user", "alice");
    }

    private static Map<String, Object> body(Object ids) {
        Map<String, Object> body = new HashMap<>();
        body.put("ids", ids);
        return body;
    }

    @Test
    void pagePassesFiltersForCurrentUser() {
        Map<String, Object> page = new HashMap<>();
        page.put("total", 3L);
        when(service.pageMine("alice", 2, 50, 1, "approval", "abc")).thenReturn(page);

        assertEquals(page, controller.page(2, 50, 1, "approval", "abc", session));
    }

    @Test
    void readDeleteAndClearReturnCounts() {
        when(service.markReadByIds(anyString(), anyList())).thenReturn(2);
        when(service.deleteByIds(anyString(), anyList())).thenReturn(3);
        when(service.clearRead("alice")).thenReturn(37);

        Map<String, Object> read = controller.markReadBatch(body(Arrays.asList(1, 2L, "3")), session);
        assertEquals(true, read.get("success"));
        assertEquals(2, read.get("updated"));
        verify(service).markReadByIds("alice", Arrays.asList(1L, 2L, 3L));

        Map<String, Object> deleted = controller.deleteBatch(body(Arrays.asList(7, 8, 9)), session);
        assertEquals(3, deleted.get("deleted"));
        verify(service).deleteByIds("alice", Arrays.asList(7L, 8L, 9L));

        Map<String, Object> cleared = controller.clearRead(session);
        assertEquals(true, cleared.get("success"));
        assertEquals(37, cleared.get("deleted"));
    }

    @Test
    void badIdsAreRejected() {
        assertEquals("ids 必须是消息 ID 列表",
                assertThrows(BusinessException.class, () -> controller.deleteBatch(body("1,2"), session)).getMessage());
        assertEquals("ids 必须是消息 ID 列表",
                assertThrows(BusinessException.class, () -> controller.markReadBatch(body(Arrays.asList("x")), session)).getMessage());
        verify(service, never()).deleteByIds(anyString(), anyList());
    }

    @Test
    void missingIdsGoToServiceAsEmpty() {
        controller.deleteBatch(null, session);
        controller.markReadBatch(new HashMap<>(), session);
        verify(service).deleteByIds("alice", Collections.<Long>emptyList());
        verify(service).markReadByIds("alice", Collections.<Long>emptyList());
    }

    @Test
    void notLoggedIn() {
        MockHttpSession anonymous = new MockHttpSession();
        assertThrows(BusinessException.class, () -> controller.clearRead(anonymous));
        verify(service, never()).clearRead(any());
    }

}
