package com.opsflow.common.util;

import com.opsflow.dao.model.User;

/**
 * 用户的显示名：「姓名 (用户名)」，半角括号、前面一个空格；没有姓名时只显示用户名。
 * 前端同样的规则见 static/js/utils.js 的 formatUserDisplay，两边要一起改。
 */
public final class UserDisplayName {

    private UserDisplayName() {
    }

    public static String of(User user) {
        return user == null ? null : of(user.getRealName(), user.getUsername());
    }

    public static String of(String realName, String username) {
        String name = realName == null ? "" : realName.trim();
        return name.isEmpty() ? username : name + " (" + username + ")";
    }
}
