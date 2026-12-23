package com.opsflow.common.util;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.User;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 构建任务创建人写入与展示解析。
 * <p>
 * admin 等未入库账号只有 session 用户名、没有 user.id 时，将 creatorUsername 写入 buildParameters，
 * 列表展示时优先读取，避免回退到操作系统用户名。
 * </p>
 */
public final class BuildJobCreatorUtils {

    public static final String CREATOR_USERNAME_KEY = "creatorUsername";

    private BuildJobCreatorUtils() {
    }

    public static void stampCreator(ObjectMapper mapper, BuildJob job, Long creatorId, String creatorUsername) {
        if (job == null) {
            return;
        }
        if (creatorId != null) {
            job.setCreatorId(creatorId);
        }
        if (!StringUtils.hasText(creatorUsername)) {
            return;
        }
        Map<String, Object> params = parseParams(mapper, job.getBuildParameters());
        params.put(CREATOR_USERNAME_KEY, creatorUsername.trim());
        job.setBuildParameters(writeParams(mapper, params));
    }

    public static String resolveCreatorName(ObjectMapper mapper, UserMapper userMapper, BuildJob job) {
        if (job == null) {
            return "-";
        }
        String fromParams = readCreatorUsername(mapper, job.getBuildParameters());
        if (StringUtils.hasText(fromParams)) {
            return fromParams.trim();
        }
        if (job.getCreatorId() != null) {
            User user = userMapper.selectById(job.getCreatorId());
            if (user != null) {
                if (StringUtils.hasText(user.getUsername())) {
                    return user.getUsername().trim();
                }
                if (StringUtils.hasText(user.getRealName())) {
                    return user.getRealName().trim();
                }
            }
            return "用户#" + job.getCreatorId();
        }
        return "-";
    }

    /** 代码推送自动触发：触发人记的是 {@code webhook} 或 {@code webhook(推送人)}，推送人是代码仓库里的名字 */
    public static boolean isCodePush(String creatorName) {
        String name = creatorName != null ? creatorName.trim().toLowerCase(Locale.ROOT) : "";
        return "webhook".equals(name) || name.startsWith("webhook(");
    }

    /**
     * 触发人对应的账号，用来给本人发通知。{@link #resolveCreatorName} 的结果只用于显示（可能是姓名或占位文本），
     * 不能拿来找人。代码推送触发、找不到对应账号时返回 null。
     */
    public static User resolveCreatorUser(ObjectMapper mapper, UserMapper userMapper, BuildJob job) {
        if (job == null) {
            return null;
        }
        String name = readCreatorUsername(mapper, job.getBuildParameters());
        // 代码推送触发的任务，creator_id 沿用上一次手动运行的人，不能按它找
        return isCodePush(name) ? null : findUser(userMapper, job.getCreatorId(), name);
    }

    /**
     * 按记录下来的用户 ID 和名字准确找到账号，找不到返回 null。
     * <ul>
     *   <li>没有名字：按 ID；</li>
     *   <li>ID 对应账号的用户名或姓名就是这个名字：用这个账号；</li>
     *   <li>对不上（ID 可能沿用了上一次的创建人，或者没有记 ID）：按用户名完全匹配，不按姓名猜。</li>
     * </ul>
     */
    public static User findUser(UserMapper userMapper, Long id, String name) {
        User byId = id != null ? userMapper.selectById(id) : null;
        if (!StringUtils.hasText(name)) {
            return byId;
        }
        String expected = name.trim();
        if (byId != null && (sameUsername(byId, expected)
                || byId.getRealName() != null && expected.equals(byId.getRealName().trim()))) {
            return byId;
        }
        User byName = userMapper.selectOne(new QueryWrapper<User>().eq("username", expected).last("LIMIT 1"));
        // 数据库比较会忽略重音和末尾空格，再核对一次
        return byName != null && sameUsername(byName, expected) ? byName : null;
    }

    private static boolean sameUsername(User user, String expected) {
        return user.getUsername() != null && expected.equalsIgnoreCase(user.getUsername().trim());
    }

    private static String readCreatorUsername(ObjectMapper mapper, String json) {
        Object value = parseParams(mapper, json).get(CREATOR_USERNAME_KEY);
        return value != null ? String.valueOf(value).trim() : null;
    }

    private static Map<String, Object> parseParams(ObjectMapper mapper, String json) {
        if (!StringUtils.hasText(json)) {
            return new HashMap<>();
        }
        try {
            Map<String, Object> map = mapper.readValue(json, new TypeReference<Map<String, Object>>() {});
            return map != null ? new HashMap<>(map) : new HashMap<>();
        } catch (Exception ignored) {
            return new HashMap<>();
        }
    }

    private static String writeParams(ObjectMapper mapper, Map<String, Object> params) {
        try {
            return mapper.writeValueAsString(params);
        } catch (Exception e) {
            throw new IllegalStateException("序列化构建参数失败", e);
        }
    }
}
