package com.opsflow.service.account;

import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.opsflow.common.util.PasswordHasher;
import com.opsflow.dao.mapper.RoleMapper;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.mapper.UserRoleMapper;
import com.opsflow.dao.model.Role;
import com.opsflow.dao.model.User;
import com.opsflow.dao.model.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 外部来源（LDAP、单点登录）首次登录建号的公共逻辑：用户名整理与去重、建号（不可用的随机密码）、按角色代码分配角色。
 */
class ExternalAccountProvisionerTest {

    private final List<User> users = new ArrayList<>();
    private final AtomicLong ids = new AtomicLong(100);
    private ExternalAccountProvisioner provisioner;
    private RoleMapper roleMapper;
    private UserRoleMapper userRoleMapper;
    private UserMapper userMapper;

    @BeforeEach
    void setUp() {
        userMapper = mock(UserMapper.class);
        when(userMapper.selectCount(any())).thenAnswer(inv -> (long) (findUser(inv.getArgument(0)) == null ? 0 : 1));
        when(userMapper.selectOne(any())).thenAnswer(inv -> findUser(inv.getArgument(0)));
        when(userMapper.insert(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(ids.incrementAndGet());
            users.add(u);
            return 1;
        });
        roleMapper = mock(RoleMapper.class);
        userRoleMapper = mock(UserRoleMapper.class);
        provisioner = new ExternalAccountProvisioner();
        ReflectionTestUtils.setField(provisioner, "userMapper", userMapper);
        ReflectionTestUtils.setField(provisioner, "roleMapper", roleMapper);
        ReflectionTestUtils.setField(provisioner, "userRoleMapper", userRoleMapper);
    }

    /** 条件里只有 username = ?：按参数值查，不区分大小写（同 MySQL utf8mb4_unicode_ci） */
    private User findUser(Wrapper<User> wrapper) {
        AbstractWrapper<?, ?, ?> w = (AbstractWrapper<?, ?, ?>) wrapper;
        w.getSqlSegment();
        String name = String.valueOf(w.getParamNameValuePairs().values().iterator().next()).toLowerCase(Locale.ROOT);
        return users.stream().filter(u -> u.getUsername().toLowerCase(Locale.ROOT).equals(name)).findFirst().orElse(null);
    }

    private void existing(String username) {
        User u = new User();
        u.setId(ids.incrementAndGet());
        u.setUsername(username);
        users.add(u);
    }

    @Test
    void sanitizeKeepsLettersDigitsDotDashUnderscoreAndReplacesTheRest() {
        assertEquals("zhang.san", ExternalAccountProvisioner.sanitizeUsername(" zhang.san "));
        assertEquals("zhang_san", ExternalAccountProvisioner.sanitizeUsername("zhang san"));
        assertEquals("a_b", ExternalAccountProvisioner.sanitizeUsername("a+%b"));
        assertEquals("ou_7d8a", ExternalAccountProvisioner.sanitizeUsername("ou_7d8a"));
        // 首尾的符号去掉
        assertEquals("abc", ExternalAccountProvisioner.sanitizeUsername("._abc-_"));
        // 只剩符号或全是中文：用不了，由调用方换下一个候选
        assertNull(ExternalAccountProvisioner.sanitizeUsername("张三"));
        assertNull(ExternalAccountProvisioner.sanitizeUsername("..."));
        assertNull(ExternalAccountProvisioner.sanitizeUsername(null));
        assertNull(ExternalAccountProvisioner.sanitizeUsername("  "));
        // 留出去重后缀的长度，库里 username 是 varchar(50)
        String longName = ExternalAccountProvisioner.sanitizeUsername("a".repeat(80));
        assertEquals(ExternalAccountProvisioner.USERNAME_BASE_MAX, longName.length());
        assertTrue(ExternalAccountProvisioner.USERNAME_BASE_MAX <= 45);
    }

    @Test
    void availableUsernameAddsNumericSuffixOnConflictIgnoringCase() {
        assertEquals("zhangsan", provisioner.availableUsername("zhangsan"));
        existing("ZhangSan");
        assertEquals("zhangsan-2", provisioner.availableUsername("zhangsan"));
        existing("zhangsan-2");
        assertEquals("zhangsan-3", provisioner.availableUsername("zhangsan"));
    }

    @Test
    void createdAccountHasSourceProfileAndAnUnusablePassword() {
        User user = provisioner.createAccount("zhangsan", "张三", "zhangsan@example.com", "+8613800000000", "feishu");

        assertEquals(1, users.size());
        assertEquals("zhangsan", user.getUsername());
        assertEquals("feishu", user.getSource());
        assertEquals("张三", user.getRealName());
        assertEquals("zhangsan@example.com", user.getEmail());
        assertEquals("+8613800000000", user.getPhone());
        assertEquals(1, user.getStatus());
        // 随机密码的哈希：空密码、用户名、邮箱都匹配不上，账号密码登录进不来
        assertFalse(PasswordHasher.needsUpgrade(user.getPassword()), "存的是哈希，不是明文");
        for (String guess : new String[]{"", "zhangsan", "zhangsan@example.com", "123456"}) {
            assertFalse(PasswordHasher.matches(guess, user.getPassword()), guess);
        }
        User other = provisioner.createAccount("lisi", null, null, null, "feishu");
        assertNotEquals(user.getPassword(), other.getPassword());
        assertNull(other.getRealName());
    }

    @Test
    void assignsRoleByCodeAndSkipsMissingOrDisabledRoles() {
        User user = provisioner.createAccount("zhangsan", null, null, null, "feishu");
        Role viewer = new Role();
        viewer.setId(4L);
        viewer.setCode("VIEWER");
        viewer.setStatus(1);
        when(roleMapper.selectOne(any())).thenReturn(viewer);

        assertTrue(provisioner.assignRoleByCode(user, "VIEWER"));
        ArgumentCaptor<UserRole> captor = ArgumentCaptor.forClass(UserRole.class);
        verify(userRoleMapper).insert(captor.capture());
        assertEquals(user.getId(), captor.getValue().getUserId());
        assertEquals(4L, captor.getValue().getRoleId());
    }

    @Test
    void missingDisabledOrBlankRoleAssignsNothing() {
        User user = provisioner.createAccount("zhangsan", null, null, null, "feishu");
        assertFalse(provisioner.assignRoleByCode(user, ""));
        assertFalse(provisioner.assignRoleByCode(user, "NOPE"));
        Role disabled = new Role();
        disabled.setId(9L);
        disabled.setCode("OLD");
        disabled.setStatus(0);
        when(roleMapper.selectOne(any())).thenReturn(disabled);
        assertFalse(provisioner.assignRoleByCode(user, "OLD"));
        verify(userRoleMapper, never()).insert(any(UserRole.class));
    }

    // ---------- 登录时按外部资料更新本地账号（LDAP、单点登录共用） ----------

    private static User account(String realName, String email, String phone) {
        User u = new User();
        u.setId(7L);
        u.setUsername("zhangsan");
        u.setRealName(realName);
        u.setEmail(email);
        u.setPhone(phone);
        return u;
    }

    @Test
    void syncProfileUpdatesOnlyChangedFieldsWithAPatch() {
        User user = account("张三", "old@corp.com", "13800000000");

        assertTrue(provisioner.syncProfile(user, "张三丰", "new@corp.com", "13900000000"));

        ArgumentCaptor<User> patch = ArgumentCaptor.forClass(User.class);
        verify(userMapper).updateById(patch.capture());
        assertEquals(7L, patch.getValue().getId());
        assertEquals("张三丰", patch.getValue().getRealName());
        assertEquals("new@corp.com", patch.getValue().getEmail());
        assertEquals("13900000000", patch.getValue().getPhone());
        assertNull(patch.getValue().getUsername(), "补丁只带要改的字段");
        assertEquals("张三丰", user.getRealName());
        assertEquals("new@corp.com", user.getEmail());
        assertEquals("13900000000", user.getPhone());
    }

    @Test
    void syncProfileKeepsLocalValuesWhenExternalValuesAreBlank() {
        User user = account("张三", "old@corp.com", "13800000000");

        assertTrue(provisioner.syncProfile(user, "  ", null, "13900000000"));

        ArgumentCaptor<User> patch = ArgumentCaptor.forClass(User.class);
        verify(userMapper).updateById(patch.capture());
        assertNull(patch.getValue().getRealName());
        assertNull(patch.getValue().getEmail());
        assertEquals("13900000000", patch.getValue().getPhone());
        assertEquals("张三", user.getRealName());
        assertEquals("old@corp.com", user.getEmail());
    }

    @Test
    void syncProfileDoesNotWriteWhenNothingChanged() {
        User user = account("张三", "zs@corp.com", "13800000000");

        assertFalse(provisioner.syncProfile(user, "张三", "zs@corp.com", "13800000000"));
        assertFalse(provisioner.syncProfile(user, null, null, null));

        verify(userMapper, never()).updateById(any(User.class));
    }

    @Test
    void syncProfileTruncatesLikeAccountCreation() {
        User user = account(null, null, null);
        String longName = String.join("", java.util.Collections.nCopies(120, "a"));
        String longPhone = "1234567890123456789012345";

        provisioner.syncProfile(user, longName, longName + "@corp.com", longPhone);

        assertEquals(100, user.getRealName().length());
        assertEquals(100, user.getEmail().length());
        assertEquals(20, user.getPhone().length());
        // 截断后和本地值相同：不再写库
        org.mockito.Mockito.clearInvocations(userMapper);
        assertFalse(provisioner.syncProfile(user, longName, longName + "@corp.com", longPhone));
        verify(userMapper, never()).updateById(any(User.class));
    }

    // ---- 单点登录自动建号的用户名：允许各国文字（2026-12-08 用户确认「用户名使用真实姓名」） ----

    @Test
    void displayUsernameKeepsLettersOfAnyScript() {
        assertEquals("张三", ExternalAccountProvisioner.sanitizeDisplayUsername(" 张三 "));
        assertEquals("José", ExternalAccountProvisioner.sanitizeDisplayUsername("José"));
        assertEquals("Ελένη", ExternalAccountProvisioner.sanitizeDisplayUsername("Ελένη"));
        assertEquals("Иван", ExternalAccountProvisioner.sanitizeDisplayUsername("Иван"));
        assertEquals("jack", ExternalAccountProvisioner.sanitizeDisplayUsername("jack"));
        assertEquals("zhang.san-01", ExternalAccountProvisioner.sanitizeDisplayUsername("zhang.san-01"));
    }

    @Test
    void displayUsernameReplacesSpacesAndSymbolsAndTrimsSymbols() {
        assertEquals("Jack_Chen", ExternalAccountProvisioner.sanitizeDisplayUsername("Jack Chen"));
        assertEquals("张_三", ExternalAccountProvisioner.sanitizeDisplayUsername("张  三!"));
        assertEquals("a_b", ExternalAccountProvisioner.sanitizeDisplayUsername("a+%b"));
        assertEquals("a.b", ExternalAccountProvisioner.sanitizeDisplayUsername("__a.b--"));
        // 表情等不是字母：换成 _ 后去掉首尾
        assertEquals("张三", ExternalAccountProvisioner.sanitizeDisplayUsername("\uD83D\uDE00张三\uD83D\uDE00"));
        assertEquals("a_b", ExternalAccountProvisioner.sanitizeDisplayUsername("a\uD83D\uDE00b"));
    }

    @Test
    void displayUsernameWithoutLettersOrDigitsIsNull() {
        assertNull(ExternalAccountProvisioner.sanitizeDisplayUsername(null));
        assertNull(ExternalAccountProvisioner.sanitizeDisplayUsername("   "));
        assertNull(ExternalAccountProvisioner.sanitizeDisplayUsername("!!!"));
        assertNull(ExternalAccountProvisioner.sanitizeDisplayUsername("._-"));
        assertNull(ExternalAccountProvisioner.sanitizeDisplayUsername("\uD83D\uDE00"));
    }

    @Test
    void displayUsernameIsAtMost45CharactersCountedByCodePoint() {
        String cjk = ExternalAccountProvisioner.sanitizeDisplayUsername("张".repeat(80));
        assertEquals(ExternalAccountProvisioner.USERNAME_BASE_MAX, cjk.codePointCount(0, cjk.length()));
        // 补充平面的字母（如 CJK 扩展 B 的「𠀀」）不能被截成半个
        String ext = ExternalAccountProvisioner.sanitizeDisplayUsername("\uD840\uDC00".repeat(60));
        assertEquals(ExternalAccountProvisioner.USERNAME_BASE_MAX, ext.codePointCount(0, ext.length()));
        assertEquals("\uD840\uDC00".repeat(45), ext);
        // 截断后末尾是符号时去掉
        String cut = ExternalAccountProvisioner.sanitizeDisplayUsername("a".repeat(44) + " b");
        assertEquals("a".repeat(44), cut);
    }

    @Test
    void preferredUsernameTriesRealNameThenEmailPrefixThenIds() {
        assertEquals("张三", ExternalAccountProvisioner.preferredUsername("张三", "zs@corp.com", "u_1"));
        assertEquals("zs", ExternalAccountProvisioner.preferredUsername("  ", "zs@corp.com", "u_1"));
        assertEquals("zs", ExternalAccountProvisioner.preferredUsername("!!!", "zs@corp.com", "u_1"));
        assertEquals("u_1", ExternalAccountProvisioner.preferredUsername("!!!", "@corp.com", "u_1", "ou_1"));
        assertEquals("ou_1", ExternalAccountProvisioner.preferredUsername(null, null, null, "ou_1"));
        // 邮箱前缀也按各国文字整理
        assertEquals("张三", ExternalAccountProvisioner.preferredUsername(null, "张三@corp.com", "u_1"));
        assertNull(ExternalAccountProvisioner.preferredUsername(null, null));
        assertNull(ExternalAccountProvisioner.preferredUsername("!!!", "!!@x", "  ", null));
    }

    @Test
    void ldapSanitizeRuleIsUnchanged() {
        // LDAP 用户名规则不变：只保留英文字母、数字和 . _ -
        assertNull(ExternalAccountProvisioner.sanitizeUsername("张三"));
        assertEquals("Jos_Chen", ExternalAccountProvisioner.sanitizeUsername("José Chen"));
        assertEquals("zhang_san", ExternalAccountProvisioner.sanitizeUsername("zhang san"));
    }
}
