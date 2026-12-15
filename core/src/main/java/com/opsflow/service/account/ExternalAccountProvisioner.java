package com.opsflow.service.account;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.opsflow.common.util.PasswordHasher;
import com.opsflow.dao.mapper.RoleMapper;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.mapper.UserRoleMapper;
import com.opsflow.dao.model.Role;
import com.opsflow.dao.model.User;
import com.opsflow.dao.model.UserRole;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/**
 * 外部来源账号（LDAP、单点登录等）首次登录自动建号的公共逻辑：
 * 用户名整理与去重、建号（存不可用的随机密码，账号密码登录进不来）、按角色代码分配默认角色。
 * <p>只负责「新建」，不按邮箱、手机号等去关联已有账号——怎么判断是不是同一个人由调用方决定。</p>
 * <p>另有 {@link #syncProfile}：已对应上的外部账号每次登录时按外部资料更新姓名、邮箱、手机号，
 * 哪些账号要同步（如只同步来源一致的）也由调用方决定。</p>
 */
@Slf4j
@Service
public class ExternalAccountProvisioner {

    /** 库里 username 是 varchar(50)：整理后的用户名最长 45，给去重后缀（如 -2、-123）留出位置 */
    public static final int USERNAME_BASE_MAX = 45;

    /** 同名时最多试到 -999，再冲突就放弃（调用方提示失败） */
    private static final int MAX_SUFFIX = 999;

    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private RoleMapper roleMapper;

    @Autowired
    private UserRoleMapper userRoleMapper;

    /**
     * 把外部值整理成用户名：只保留英文字母、数字和 {@code . _ -}，其他字符（空格、中文、+ 等）换成 {@code _}，
     * 连续的 {@code _} 合并，去掉首尾的符号，最长 {@link #USERNAME_BASE_MAX}。整理后没有字母或数字时返回 null，
     * 由调用方换下一个候选值。
     */
    public static String sanitizeUsername(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String s = raw.trim().replaceAll("[^A-Za-z0-9._-]", "_").replaceAll("_{2,}", "_");
        s = s.replaceAll("^[._-]+", "").replaceAll("[._-]+$", "");
        if (s.length() > USERNAME_BASE_MAX) {
            s = s.substring(0, USERNAME_BASE_MAX).replaceAll("[._-]+$", "");
        }
        return s.matches(".*[A-Za-z0-9].*") ? s : null;
    }

    /**
     * 把外部值整理成用户名，允许各国文字（单点登录自动建号用，用户名取真实姓名）：
     * 保留字母（{@link Character#isLetter}，含中文、拉丁、希腊、西里尔等）、数字和 {@code . _ -}，
     * 其他字符（空格、表情、标点等）换成 {@code _}，连续的 {@code _} 合并，去掉首尾的符号，
     * 最长 {@link #USERNAME_BASE_MAX} 个字符（按 Unicode 码点算，与库里 varchar 的字符数一致）。
     * 整理后没有字母或数字时返回 null，由调用方换下一个候选值。
     * <p>LDAP 不用这个方法：LDAP 用户名按 {@link #sanitizeUsername} 的规则（只允许英文字母）不变。</p>
     */
    public static String sanitizeDisplayUsername(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String text = Normalizer.normalize(raw.trim(), Normalizer.Form.NFC);
        StringBuilder sb = new StringBuilder();
        boolean hasLetterOrDigit = false;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isLetterOrDigit(cp)) {
                sb.appendCodePoint(cp);
                hasLetterOrDigit = true;
            } else if (cp == '.' || cp == '-') {
                sb.appendCodePoint(cp);
            } else if (sb.length() == 0 || sb.charAt(sb.length() - 1) != '_') {
                sb.append('_');
            }
        }
        if (!hasLetterOrDigit) {
            return null;
        }
        String s = trimSymbols(sb.toString());
        if (s.codePointCount(0, s.length()) > USERNAME_BASE_MAX) {
            s = trimSymbols(s.substring(0, s.offsetByCodePoints(0, USERNAME_BASE_MAX)));
        }
        return s.isEmpty() ? null : s;
    }

    private static String trimSymbols(String s) {
        return s.replaceAll("^[._-]+", "").replaceAll("[._-]+$", "");
    }

    /**
     * 单点登录自动建号的用户名候选：真实姓名 → 邮箱 @ 前面的部分 → 平台 ID（按传入顺序），
     * 用 {@link #sanitizeDisplayUsername} 整理，取第一个可用的；都不可用时返回 null。
     * 去重（加 -2、-3 后缀）由 {@link #availableUsername} 处理。
     */
    public static String preferredUsername(String realName, String email, String... platformIds) {
        List<String> candidates = new ArrayList<>();
        candidates.add(realName);
        candidates.add(emailLocalPart(email));
        if (platformIds != null) {
            candidates.addAll(Arrays.asList(platformIds));
        }
        for (String candidate : candidates) {
            String name = sanitizeDisplayUsername(candidate);
            if (name != null) {
                return name;
            }
        }
        return null;
    }

    /** 邮箱 @ 前面的部分；没有 @ 时原样返回 */
    private static String emailLocalPart(String email) {
        if (email == null) {
            return null;
        }
        int at = email.indexOf('@');
        return at >= 0 ? email.substring(0, at) : email;
    }

    /**
     * 没被占用的用户名：{@code base} 没人用就返回它，否则依次试 {@code base-2}、{@code base-3}……
     * 比较不区分大小写（与库的排序规则一致）。都被占用时返回 null。
     */
    public String availableUsername(String base) {
        if (!StringUtils.hasText(base)) {
            return null;
        }
        String name = base.trim();
        if (!exists(name)) {
            return name;
        }
        for (int i = 2; i <= MAX_SUFFIX; i++) {
            String candidate = name + "-" + i;
            if (!exists(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private boolean exists(String username) {
        Long n = userMapper.selectCount(new QueryWrapper<User>().eq("username", username));
        return n != null && n > 0;
    }

    /**
     * 新建一个启用的外部来源账号。密码列存随机值的哈希，任何密码都匹配不上，所以不能用账号密码登录。
     * 用户名已被占用（并发建号）时抛出 {@link org.springframework.dao.DuplicateKeyException}，由调用方处理。
     *
     * @param source 来源，如 ldap、feishu
     */
    public User createAccount(String username, String realName, String email, String phone, String source) {
        User user = new User();
        user.setUsername(username);
        user.setPassword(unusablePasswordHash());
        user.setRealName(limit(realName, MAX_NAME_OR_EMAIL));
        user.setEmail(limit(email, MAX_NAME_OR_EMAIL));
        user.setPhone(limit(phone, MAX_PHONE));
        user.setStatus(1);
        user.setSource(source);
        user.setCreateTime(LocalDateTime.now());
        user.setUpdateTime(LocalDateTime.now());
        userMapper.insert(user);
        return user;
    }

    /**
     * 按角色代码给账号分配一个角色。代码为空不分配；角色不存在或已停用时只打警告、不分配。
     *
     * @return 是否分配了
     */
    public boolean assignRoleByCode(User user, String roleCode) {
        if (user == null || !StringUtils.hasText(roleCode)) {
            return false;
        }
        Role role = roleMapper.selectOne(new QueryWrapper<Role>().eq("code", roleCode.trim()).last("LIMIT 1"));
        if (role == null || (role.getStatus() != null && role.getStatus() == 0)) {
            log.warn("默认角色 {} 不存在或已停用，用户 {} 未分配角色", roleCode, user.getUsername());
            return false;
        }
        UserRole ur = new UserRole();
        ur.setUserId(user.getId());
        ur.setRoleId(role.getId());
        ur.setCreateTime(LocalDateTime.now());
        userRoleMapper.insert(ur);
        return true;
    }

    /** 姓名、邮箱的最大长度（与建号一致） */
    public static final int MAX_NAME_OR_EMAIL = 100;
    /** 手机号的最大长度（与建号一致） */
    public static final int MAX_PHONE = 20;

    /**
     * 登录时按外部资料更新本地账号：外部值为空时保留本地值，截断同建号，只写有变化的字段（补丁更新），都没变不写库。
     * 同时更新传入的 {@code user} 对象，调用方后续用到的就是新值。
     *
     * @param phone 不同步手机号时传 null（如 LDAP）
     * @return 是否写了库
     */
    public boolean syncProfile(User user, String realName, String email, String phone) {
        String name = limit(realName, MAX_NAME_OR_EMAIL);
        String mail = limit(email, MAX_NAME_OR_EMAIL);
        String mobile = limit(phone, MAX_PHONE);
        User patch = new User();
        patch.setId(user.getId());
        boolean changed = false;
        if (name != null && !name.equals(user.getRealName())) {
            patch.setRealName(name);
            user.setRealName(name);
            changed = true;
        }
        if (mail != null && !mail.equals(user.getEmail())) {
            patch.setEmail(mail);
            user.setEmail(mail);
            changed = true;
        }
        if (mobile != null && !mobile.equals(user.getPhone())) {
            patch.setPhone(mobile);
            user.setPhone(mobile);
            changed = true;
        }
        if (changed) {
            userMapper.updateById(patch);
        }
        return changed;
    }

    /** 随机值的哈希：password 列非空，又不能让任何密码匹配上 */
    public static String unusablePasswordHash() {
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        return PasswordHasher.hash(Base64.getEncoder().encodeToString(random));
    }

    /** 去掉首尾空白，空值为 null，超长截断 */
    public static String limit(String v, int max) {
        if (!StringUtils.hasText(v)) {
            return null;
        }
        String t = v.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
