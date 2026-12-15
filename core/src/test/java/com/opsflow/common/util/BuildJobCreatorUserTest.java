package com.opsflow.common.util;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.User;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 按触发人找账号：只认用户 ID 和用户名，不按显示用的姓名猜 */
class BuildJobCreatorUserTest {

    private final ObjectMapper json = new ObjectMapper();
    private final UserMapper mapper = mock(UserMapper.class);

    private static User user(long id, String username, String realName) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        u.setRealName(realName);
        return u;
    }

    private static BuildJob job(Long creatorId, String creatorUsername) {
        BuildJob job = new BuildJob();
        job.setCreatorId(creatorId);
        if (creatorUsername != null) {
            job.setBuildParameters("{\"creatorUsername\":\"" + creatorUsername + "\"}");
        }
        return job;
    }

    @Test
    void 没有名字时按ID() {
        User alice = user(5, "alice", "张三");
        when(mapper.selectById(5L)).thenReturn(alice);
        assertSame(alice, BuildJobCreatorUtils.resolveCreatorUser(json, mapper, job(5L, null)));
    }

    @Test
    void 没有ID时按用户名() {
        User admin = user(1, "admin", null);
        when(mapper.selectOne(any())).thenReturn(admin);
        assertSame(admin, BuildJobCreatorUtils.resolveCreatorUser(json, mapper, job(null, "admin")));
    }

    @Test
    void ID和名字对不上时以名字为准() {
        User bob = user(6, "bob", null);
        when(mapper.selectById(5L)).thenReturn(user(5, "alice", "张三"));
        when(mapper.selectOne(any())).thenReturn(bob);
        assertSame(bob, BuildJobCreatorUtils.resolveCreatorUser(json, mapper, job(5L, "bob")));
    }

    @Test
    void 记的是姓名时只认ID对应的人() {
        User alice = user(5, "alice", "张三");
        when(mapper.selectById(5L)).thenReturn(alice);
        assertSame(alice, BuildJobCreatorUtils.findUser(mapper, 5L, "张三"));
        // 只有姓名、没有 ID：不猜
        assertNull(BuildJobCreatorUtils.findUser(mapper, null, "张三"));
    }

    @Test
    void 数据库宽松匹配到的近似用户名不算() {
        when(mapper.selectOne(any())).thenReturn(user(8, "rené", null));
        assertNull(BuildJobCreatorUtils.findUser(mapper, null, "rene"));
    }

    @Test
    void 代码推送触发时不找人_哪怕记着上一次的创建人() {
        when(mapper.selectById(5L)).thenReturn(user(5, "alice", null));
        assertNull(BuildJobCreatorUtils.resolveCreatorUser(json, mapper, job(5L, "webhook")));
        assertNull(BuildJobCreatorUtils.resolveCreatorUser(json, mapper, job(5L, "webhook(alice)")));
        assertTrue(BuildJobCreatorUtils.isCodePush("Webhook(bob)"));
        assertFalse(BuildJobCreatorUtils.isCodePush("webhooker"));
        assertEquals("webhook(alice)", BuildJobCreatorUtils.resolveCreatorName(json, mapper, job(5L, "webhook(alice)")));
    }
}
