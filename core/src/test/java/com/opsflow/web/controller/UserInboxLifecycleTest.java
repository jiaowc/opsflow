package com.opsflow.web.controller;

import com.opsflow.api.dto.UserDTO;
import com.opsflow.service.InboxMessageService;
import com.opsflow.web.security.SessionAccountChecker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.Invocation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 站内信按用户名存储，要跟着用户的生命周期走：删除用户时一并删掉他的站内信，
 * 否则新建同名账号会看到旧账号的站内信；改用户名时把站内信转给新名字，并让被改名的人重新登录。
 */
class UserInboxLifecycleTest {

    private static final long TARGET_ID = 7L;
    private static final long ADMIN_ID = 1L;

    private UserControllerTestSupport support;
    private UserController controller;
    private InboxMessageService inbox;
    private SessionAccountChecker sessionAccountChecker;

    @BeforeEach
    void setUp() {
        support = new UserControllerTestSupport().givenUser(TARGET_ID, "u1").givenUser(ADMIN_ID, "admin")
                .loginAs(ADMIN_ID, "admin");
        controller = support.controller;
        inbox = support.inboxMessageService;
        sessionAccountChecker = support.sessionAccountChecker;
    }

    @AfterEach
    void tearDown() {
        support.logout();
    }

    @Test
    void 删除用户时删掉他的站内信() {
        controller.deleteUser(TARGET_ID);
        assertEquals(List.of("removeAllOf(u1)"), inboxCalls());
    }

    @Test
    void 删除用户在一个事务里_站内信清理失败时用户不会被删一半() {
        Method delete = ReflectionUtils.findMethod(UserController.class, "deleteUser", Long.class);
        assertNotNull(delete);
        Transactional tx = delete.getAnnotation(Transactional.class);
        assertNotNull(tx, "deleteUser 要有 @Transactional");
        assertTrue(Arrays.asList(tx.rollbackFor()).contains(Exception.class));
    }

    @Test
    void 改用户名时站内信转给新名字并作废他的会话() {
        controller.updateUser(TARGET_ID, UserControllerTestSupport.rename("u2"));
        assertEquals(List.of("renameRecipient(u1,u2)"), inboxCalls());
        verify(sessionAccountChecker).revokeOtherSessions(TARGET_ID);
    }

    @Test
    void 改自己的用户名_当前会话里的名字跟着改() {
        controller.updateUser(ADMIN_ID, UserControllerTestSupport.rename("root"));
        assertEquals(List.of("renameRecipient(admin,root)"), inboxCalls());
        assertEquals("root", support.request.getSession().getAttribute("user"));
    }

    @Test
    void 对照_用户名没变时不动站内信也不作废会话() {
        UserDTO req = new UserDTO();
        req.setUsername("u1");
        req.setRealName("张三");
        controller.updateUser(TARGET_ID, req);
        assertEquals(List.of(), inboxCalls());
        verify(sessionAccountChecker, never()).revokeOtherSessions(anyLong());
    }

    /** 站内信服务上被调用过的方法，形如 removeAllOf(u1)；修复前没有这两个方法，不能直接 verify */
    private List<String> inboxCalls() {
        return mockingDetails(inbox).getInvocations().stream()
                .map(UserInboxLifecycleTest::describe)
                .collect(Collectors.toList());
    }

    private static String describe(Invocation invocation) {
        return invocation.getMethod().getName() + "(" + Arrays.stream(invocation.getArguments())
                .map(String::valueOf).collect(Collectors.joining(",")) + ")";
    }
}
