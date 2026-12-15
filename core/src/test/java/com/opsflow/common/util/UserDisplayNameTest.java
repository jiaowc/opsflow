package com.opsflow.common.util;

import com.opsflow.dao.model.User;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 用户显示名统一为「姓名 (用户名)」：半角括号，前面一个空格；没有姓名时只显示用户名（S7）。
 * 前端同样的规则见 utils.js 的 formatUserDisplay。
 */
class UserDisplayNameTest {

    @Test
    void realNameAndUsername() {
        assertEquals("张三 (zhangsan)", UserDisplayName.of("张三", "zhangsan"));
        assertEquals("张三 (zhangsan)", UserDisplayName.of("  张三 ", "zhangsan"));
    }

    @Test
    void blankRealNameShowsUsernameOnly() {
        assertEquals("zhangsan", UserDisplayName.of(null, "zhangsan"));
        assertEquals("zhangsan", UserDisplayName.of("  ", "zhangsan"));
    }

    @Test
    void fromUser() {
        User user = new User();
        user.setUsername("lisi");
        user.setRealName("李四");
        assertEquals("李四 (lisi)", UserDisplayName.of(user));
        assertNull(UserDisplayName.of((User) null));
    }
}
