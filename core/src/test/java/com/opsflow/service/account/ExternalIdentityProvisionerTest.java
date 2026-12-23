package com.opsflow.service.account;

import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.opsflow.common.util.PasswordHasher;
import com.opsflow.dao.mapper.RoleMapper;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.mapper.UserRoleMapper;
import com.opsflow.dao.model.AuditLog;
import com.opsflow.dao.model.Role;
import com.opsflow.dao.model.User;
import com.opsflow.service.AuditLogService;
import com.opsflow.service.ExternalIdentityService;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 外部登录首次登录自动建号（核心公共步骤，OIDC 和企业版单点登录共用）：
 * 外部身份的登录方式标识（如 oidc:kc）和账号来源（如 oidc）可以不同；只新建、不关联已有账号；记审计。
 */
class ExternalIdentityProvisionerTest {

    private static final ExternalLoginMethod OIDC = ExternalLoginMethod.of("oidc:kc", "oidc", "公司统一登录")
            .auditAction("OIDC 首次登录自动建号")
            .callbackPath("/api/auth/oidc/kc/callback");

    private final List<User> users = new ArrayList<>();
    private final AtomicLong ids = new AtomicLong(100);
    private ExternalIdentityProvisioner provisioner;
    private ExternalIdentityService identities;
    private AuditLogService auditLogService;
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
        RoleMapper roleMapper = mock(RoleMapper.class);
        Role role = new Role();
        role.setId(4L);
        role.setCode("VIEWER");
        role.setStatus(1);
        when(roleMapper.selectOne(any())).thenReturn(role);

        ExternalAccountProvisioner accounts = new ExternalAccountProvisioner();
        ReflectionTestUtils.setField(accounts, "userMapper", userMapper);
        ReflectionTestUtils.setField(accounts, "roleMapper", roleMapper);
        ReflectionTestUtils.setField(accounts, "userRoleMapper", mock(UserRoleMapper.class));

        identities = mock(ExternalIdentityService.class);
        auditLogService = mock(AuditLogService.class);
        provisioner = new ExternalIdentityProvisioner();
        ReflectionTestUtils.setField(provisioner, "accountProvisioner", accounts);
        ReflectionTestUtils.setField(provisioner, "externalIdentityService", identities);
        ReflectionTestUtils.setField(provisioner, "auditLogService", auditLogService);
    }

    private User findUser(Wrapper<User> wrapper) {
        AbstractWrapper<?, ?, ?> w = (AbstractWrapper<?, ?, ?>) wrapper;
        w.getSqlSegment();
        String name = String.valueOf(w.getParamNameValuePairs().values().iterator().next()).toLowerCase(Locale.ROOT);
        return users.stream().filter(u -> u.getUsername().toLowerCase(Locale.ROOT).equals(name)).findFirst().orElse(null);
    }

    @Test
    void 建号_来源和外部身份的登录方式分开_资料带入_默认角色_写外部身份() {
        User u = provisioner.provision(OIDC, "sub-1", new ExternalProfile("Alice", "alice@example.com", null), "VIEWER");
        assertEquals("Alice", u.getUsername());
        assertEquals("oidc", u.getSource());
        assertEquals("alice@example.com", u.getEmail());
        assertFalse(PasswordHasher.matches("", u.getPassword()));
        verify(identities).bind(u.getId(), "oidc:kc", "sub-1");
    }

    @Test
    void 重名加后缀_绝不关联已有账号() {
        User existing = new User();
        existing.setId(1L);
        existing.setUsername("Alice");
        existing.setSource("local");
        users.add(existing);
        User u = provisioner.provision(OIDC, "sub-1", new ExternalProfile("Alice", null, null), "VIEWER");
        assertEquals("Alice-2", u.getUsername());
        verify(identities, never()).bind(eq(1L), anyString(), anyString());
    }

    @Test
    void 资料里有用户名时优先用它_没有时照旧按姓名_邮箱前缀_外部ID() {
        assertEquals("alice", provisioner.provision(OIDC, "sub-1",
                new ExternalProfile("alice", "Alice Wang", "aw@example.com", null), "").getUsername());
        assertEquals("Alice_Wang", provisioner.provision(OIDC, "sub-2",
                new ExternalProfile("  ", "Alice Wang", "aw@example.com", null), "").getUsername());
    }

    @Test
    void 没有姓名和邮箱时用外部ID() {
        assertEquals("sub-1", provisioner.provision(OIDC, "sub-1", null, "").getUsername());
    }

    @Test
    void 外部ID为空时不建号() {
        assertNull(provisioner.provision(OIDC, "  ", ExternalProfile.empty(), "VIEWER"));
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    void 外部身份写入失败时不返回账号() {
        doThrow(new IllegalStateException("dup")).when(identities).bind(anyLong(), anyString(), anyString());
        assertNull(provisioner.provision(OIDC, "sub-1", ExternalProfile.empty(), "VIEWER"));
    }

    @Test
    void 写审计_动作和路径由登录方式给出() {
        User u = provisioner.provision(OIDC, "sub-1", new ExternalProfile("Alice", null, null), "VIEWER");
        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogService).record(captor.capture());
        AuditLog log = captor.getValue();
        assertEquals("OIDC 首次登录自动建号", log.getAction());
        assertEquals("/api/auth/oidc/kc/callback", log.getPath());
        assertEquals(String.valueOf(u.getId()), log.getTargetId());
        assertTrue(log.getRequestSummary().contains("source=oidc"), log.getRequestSummary());
    }

    @Test
    void 只同步来源与登录方式一致的账号() {
        User mine = new User();
        mine.setId(1L);
        mine.setSource("oidc");
        User local = new User();
        local.setId(2L);
        local.setSource("local");
        ExternalProfile profile = new ExternalProfile("新名字", null, null);
        assertTrue(provisioner.syncProfile(OIDC, mine, profile));
        assertEquals("新名字", mine.getRealName());
        assertFalse(provisioner.syncProfile(OIDC, local, profile));
        assertFalse(provisioner.syncProfile(OIDC, mine, null));
    }
}
