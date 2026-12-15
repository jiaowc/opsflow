package com.opsflow.web.controller;

import com.opsflow.api.dto.UserDTO;
import com.opsflow.dao.model.User;
import com.opsflow.spi.UserAccountExtension;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 用户列表：扩展按整页一次性补字段（{@link UserAccountExtension#decorateList}），不按行查库；
 * 只实现了 {@code decorate} 的旧扩展仍然生效（默认的 decorateList 逐个调 decorate）。
 */
class UserListDecorateTest {

    private final UserControllerTestSupport support = new UserControllerTestSupport();

    @AfterEach
    void tearDown() {
        support.logout();
    }

    private void givenUsers(User... users) {
        when(support.userMapper.selectList(any())).thenReturn(new ArrayList<>(Arrays.asList(users)));
    }

    private static void put(UserDTO dto, String key, Object value) {
        Map<String, Object> extra = dto.getExtra() != null ? dto.getExtra() : new LinkedHashMap<>();
        extra.put(key, value);
        dto.setExtra(extra);
    }

    @Test
    void listCallsDecorateListOnceWithTheWholePageInOrder() {
        givenUsers(UserControllerTestSupport.user(1, "alice"), UserControllerTestSupport.user(2, "bob"));
        List<List<String>> calls = new ArrayList<>();
        support.extensions.add(new UserAccountExtension() {
            @Override
            public void decorate(User user, UserDTO dto) {
                fail("列表不应按行调 decorate");
            }

            @Override
            public void decorateList(List<User> users, List<UserDTO> dtos) {
                calls.add(users.stream().map(User::getUsername).collect(Collectors.toList()));
                for (int i = 0; i < users.size(); i++) {
                    put(dtos.get(i), "platformId", "p-" + users.get(i).getUsername());
                }
            }
        });

        List<UserDTO> list = support.controller.listUsers();

        assertEquals(1, calls.size());
        assertEquals(Arrays.asList("alice", "bob"), calls.get(0));
        assertEquals("p-alice", list.get(0).getExtra().get("platformId"));
        assertEquals("p-bob", list.get(1).getExtra().get("platformId"));
    }

    @Test
    void extensionsImplementingOnlyDecorateStillWorkInTheList() {
        givenUsers(UserControllerTestSupport.user(1, "alice"), UserControllerTestSupport.user(2, "bob"));
        support.extensions.add(new UserAccountExtension() {
            @Override
            public void decorate(User user, UserDTO dto) {
                put(dto, "legacy", user.getUsername());
            }
        });

        List<UserDTO> list = support.controller.listUsers();

        assertEquals("alice", list.get(0).getExtra().get("legacy"));
        assertEquals("bob", list.get(1).getExtra().get("legacy"));
    }

    @Test
    void emptyListDoesNotCallExtensions() {
        givenUsers();
        support.extensions.add(new UserAccountExtension() {
            @Override
            public void decorateList(List<User> users, List<UserDTO> dtos) {
                fail("没有用户时不调扩展");
            }
        });
        assertEquals(0, support.controller.listUsers().size());
    }
}
