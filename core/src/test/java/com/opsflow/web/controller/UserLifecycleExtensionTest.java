package com.opsflow.web.controller;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.spi.UserAccountExtension;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 用户扩展点要能参与删除和改名：其他模块（如企业版审批）按用户名引用用户时，
 * 删除前可以拒绝，改名后可以把引用改成新名字，且和改名在同一个事务里。
 */
class UserLifecycleExtensionTest {

    private static final long TARGET_ID = 7L;

    private UserControllerTestSupport support;
    /** 扩展上被调用过的方法，形如 beforeDelete(u1)；afterSave、decorate 不记 */
    private final List<String> calls = new ArrayList<>();
    private String rejectDeleteWith;

    @BeforeEach
    void setUp() {
        support = new UserControllerTestSupport().givenUser(TARGET_ID, "u1").givenUser(1L, "admin").loginAs(1L, "admin");
        // 修复前接口上还没有新方法：用动态代理记录调用，这样修复前也能编译
        support.extensions.add((UserAccountExtension) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{UserAccountExtension.class}, (proxy, method, args) -> {
                    String name = method.getName();
                    if ("beforeDelete".equals(name) || "afterRename".equals(name)) {
                        calls.add(name + "(" + describe(args) + ")");
                        if ("beforeDelete".equals(name) && rejectDeleteWith != null) {
                            throw new BusinessException(rejectDeleteWith);
                        }
                    }
                    return null;
                }));
    }

    @AfterEach
    void tearDown() {
        support.logout();
    }

    @Test
    void 删除用户前先问扩展_扩展拒绝时什么都不删() {
        rejectDeleteWith = "该用户是审批流「生产发布」的审批人";
        BusinessException e = assertThrows(BusinessException.class, () -> support.controller.deleteUser(TARGET_ID));
        assertEquals(rejectDeleteWith, e.getMessage());
        assertEquals(List.of("beforeDelete(u1)"), calls);
        verify(support.userMapper, never()).deleteById(anyLong());
        verify(support.inboxMessageService, never()).removeAllOf(any());
    }

    @Test
    void 对照_扩展不拒绝时照常删除() {
        support.controller.deleteUser(TARGET_ID);
        assertEquals(List.of("beforeDelete(u1)"), calls);
        verify(support.userMapper).deleteById(TARGET_ID);
    }

    @Test
    void 改用户名后通知扩展_带上旧名字() {
        support.controller.updateUser(TARGET_ID, UserControllerTestSupport.rename("u2"));
        assertEquals(List.of("afterRename(u2,u1)"), calls);
    }

    @Test
    void 对照_用户名没变时不通知改名() {
        support.controller.updateUser(TARGET_ID, UserControllerTestSupport.rename("u1"));
        assertEquals(List.of(), calls);
    }

    @Test
    void 修改用户在一个事务里_扩展同步改名失败时用户名也不改() {
        Method update = ReflectionUtils.findMethod(UserController.class, "updateUser", Long.class,
                com.opsflow.api.dto.UserDTO.class);
        assertNotNull(update);
        Transactional tx = update.getAnnotation(Transactional.class);
        assertNotNull(tx, "updateUser 要有 @Transactional");
        assertTrue(Arrays.asList(tx.rollbackFor()).contains(Exception.class));
    }

    private static String describe(Object[] args) {
        List<String> parts = new ArrayList<>();
        for (Object arg : args) {
            parts.add(arg instanceof com.opsflow.dao.model.User
                    ? ((com.opsflow.dao.model.User) arg).getUsername() : String.valueOf(arg));
        }
        return String.join(",", parts);
    }
}
