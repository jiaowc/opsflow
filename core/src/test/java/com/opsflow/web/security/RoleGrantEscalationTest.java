package com.opsflow.web.security;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.opsflow.api.dto.RoleDTO;
import com.opsflow.api.dto.UserDTO;
import com.opsflow.common.exception.AccessDeniedException;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.PermissionMapper;
import com.opsflow.dao.mapper.ProjectMapper;
import com.opsflow.dao.mapper.ProjectMemberMapper;
import com.opsflow.dao.mapper.RoleMapper;
import com.opsflow.dao.mapper.RolePermissionMapper;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.mapper.UserRoleMapper;
import com.opsflow.dao.model.Permission;
import com.opsflow.dao.model.Role;
import com.opsflow.dao.model.User;
import com.opsflow.dao.model.UserRole;
import com.opsflow.integration.ldap.LdapAuthenticator;
import com.opsflow.integration.ldap.LdapConfigService;
import com.opsflow.integration.ldap.LdapSettings;
import com.opsflow.service.ExternalIdentityService;
import com.opsflow.service.InboxMessageService;
import com.opsflow.service.PermissionService;
import com.opsflow.service.TwoFactorService;
import com.opsflow.service.impl.PermissionServiceImpl;
import com.opsflow.spi.UserAccountExtension;
import com.opsflow.web.controller.LdapController;
import com.opsflow.web.controller.PermissionController;
import com.opsflow.web.controller.RoleController;
import com.opsflow.web.controller.TwoFactorAdminController;
import com.opsflow.web.controller.UserController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BP-01：只持有用户管理、角色管理或系统配置权限的非管理员，不能授予、修改超出自己权限范围的角色和账号。
 * <p>用一个最小的 Spring 容器装配真实的控制器和 web.security 包里的组件，数据库层换成内存假数据。</p>
 */
@SuppressWarnings({"unchecked", "rawtypes"})
class RoleGrantEscalationTest {

    // 权限
    static final long P_ALL = 1L;
    static final long P_PIPELINE_VIEW = 2L;
    static final long P_PIPELINE_RUN = 4L;
    static final long P_USER_MANAGE = 21L;
    static final long P_ROLE_MANAGE = 22L;
    static final long P_SYSTEM_CONFIG = 26L;

    // 角色
    static final long R_ADMIN = 1L;
    static final long R_DEVELOPER = 2L;
    static final long R_VIEWER = 4L;
    static final long R_USER_ADMIN = 10L;
    static final long R_ROLE_ADMIN = 11L;
    static final long R_CONFIG_ADMIN = 12L;
    static final long R_USER_ADMIN_PLUS = 13L;

    // 用户
    static final long U_ADMIN = 1L;
    static final long U_USER_ADMIN = 100L;
    static final long U_ROLE_ADMIN = 101L;
    static final long U_CONFIG_ADMIN = 102L;
    static final long U_USER_ADMIN_PLUS = 103L;
    static final long U_VIEWER = 200L;

    final Map<Long, Permission> permissions = new HashMap<>();
    final Map<Long, Role> roles = new HashMap<>();
    final Map<Long, List<Long>> rolePermissions = new HashMap<>();
    final Map<Long, User> users = new HashMap<>();
    final Map<Long, List<Long>> userRoles = new HashMap<>();

    UserMapper userMapper;
    RoleMapper roleMapper;
    UserRoleMapper userRoleMapper;
    PermissionMapper permissionMapper;
    RolePermissionMapper rolePermissionMapper;
    TwoFactorService twoFactorService;
    UserAccountExtension accountExtension;
    LdapConfigService ldapConfigService;
    LdapSettings savedLdap;

    AnnotationConfigApplicationContext ctx;
    UserController userController;
    RoleController roleController;
    TwoFactorAdminController twoFactorAdminController;
    LdapController ldapController;

    @BeforeEach
    void setUp() {
        permission(P_ALL, "*", "全部权限");
        permission(P_PIPELINE_VIEW, "pipeline:view", "查看流水线");
        permission(P_PIPELINE_RUN, "pipeline:run", "运行流水线");
        permission(P_USER_MANAGE, "user:manage", "用户管理");
        permission(P_ROLE_MANAGE, "role:manage", "角色管理");
        permission(P_SYSTEM_CONFIG, "system:config", "系统配置");

        role(R_ADMIN, "ADMIN", "管理员", P_ALL);
        role(R_DEVELOPER, "DEVELOPER", "开发者", P_PIPELINE_VIEW, P_PIPELINE_RUN);
        role(R_VIEWER, "VIEWER", "只读用户", P_PIPELINE_VIEW);
        role(R_USER_ADMIN, "USER_ADMIN", "用户管理员", P_USER_MANAGE);
        role(R_ROLE_ADMIN, "ROLE_ADMIN", "角色管理员", P_ROLE_MANAGE);
        role(R_CONFIG_ADMIN, "CONFIG_ADMIN", "配置管理员", P_SYSTEM_CONFIG);
        role(R_USER_ADMIN_PLUS, "USER_ADMIN_PLUS", "用户管理员（含只读）", P_USER_MANAGE, P_PIPELINE_VIEW);

        user(U_ADMIN, "admin", R_ADMIN);
        user(U_USER_ADMIN, "u1", R_USER_ADMIN);
        user(U_ROLE_ADMIN, "u2", R_ROLE_ADMIN);
        user(U_CONFIG_ADMIN, "u3", R_CONFIG_ADMIN);
        user(U_USER_ADMIN_PLUS, "u4", R_USER_ADMIN_PLUS);
        user(U_VIEWER, "viewer", R_VIEWER);

        userMapper = mock(UserMapper.class);
        roleMapper = mock(RoleMapper.class);
        userRoleMapper = mock(UserRoleMapper.class);
        permissionMapper = mock(PermissionMapper.class);
        rolePermissionMapper = mock(RolePermissionMapper.class);
        twoFactorService = mock(TwoFactorService.class);
        accountExtension = mock(UserAccountExtension.class);
        ldapConfigService = mock(LdapConfigService.class);
        PermissionService permissionService = mock(PermissionService.class);

        when(userMapper.selectById(anyLong())).thenAnswer(i -> users.get((Long) i.getArgument(0)));
        // 用户表的列表查询只有 AdminGuard 用到（查启用的管理员），这里直接返回带 ADMIN 角色的启用用户
        when(userMapper.selectList(any(Wrapper.class))).thenAnswer(i -> users.values().stream()
                .filter(u -> !Integer.valueOf(0).equals(u.getStatus()) && userRoles.getOrDefault(u.getId(), Collections.emptyList()).contains(R_ADMIN))
                .collect(Collectors.toList()));
        when(userMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(roleMapper.selectById(anyLong())).thenAnswer(i -> roles.get((Long) i.getArgument(0)));
        when(roleMapper.selectBatchIds(any(Collection.class))).thenAnswer(i -> byIds(roles, i.getArgument(0)));
        // 按 code 查角色的地方只有 ADMIN（AdminGuard）和 LDAP 默认角色两种，测试里都是 ADMIN
        when(roleMapper.selectOne(any(Wrapper.class))).thenAnswer(i -> roles.get(R_ADMIN));
        when(roleMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(permissionMapper.selectBatchIds(any(Collection.class))).thenAnswer(i -> byIds(permissions, i.getArgument(0)));
        when(permissionMapper.selectList(any(Wrapper.class))).thenAnswer(i -> new ArrayList<>(permissions.values()));
        when(permissionMapper.selectOne(any(Wrapper.class))).thenAnswer(i -> permissions.get(P_ALL));
        when(rolePermissionMapper.selectPermissionIdsByRoleId(anyLong()))
                .thenAnswer(i -> rolePermissions.getOrDefault((Long) i.getArgument(0), Collections.emptyList()));
        when(userRoleMapper.selectRoleIdsByUserId(anyLong()))
                .thenAnswer(i -> userRoles.getOrDefault((Long) i.getArgument(0), Collections.emptyList()));
        when(userRoleMapper.selectList(any(Wrapper.class))).thenAnswer(i -> {
            List<UserRole> rows = new ArrayList<>();
            userRoles.forEach((uid, rids) -> rids.forEach(rid -> {
                if (rid == R_ADMIN) {
                    UserRole ur = new UserRole();
                    ur.setUserId(uid);
                    ur.setRoleId(rid);
                    rows.add(ur);
                }
            }));
            return rows;
        });
        when(permissionService.listPermissionCodesByUserId(anyLong()))
                .thenAnswer(i -> new ArrayList<>(codesOfUser((Long) i.getArgument(0))));

        savedLdap = new LdapSettings();
        when(ldapConfigService.load()).thenAnswer(i -> savedLdap);

        ctx = new AnnotationConfigApplicationContext();
        bean(UserMapper.class, userMapper);
        bean(RoleMapper.class, roleMapper);
        bean(UserRoleMapper.class, userRoleMapper);
        bean(PermissionMapper.class, permissionMapper);
        bean(RolePermissionMapper.class, rolePermissionMapper);
        bean(ProjectMemberMapper.class, mock(ProjectMemberMapper.class));
        bean(ProjectMapper.class, mock(ProjectMapper.class));
        bean(TwoFactorService.class, twoFactorService);
        bean(ExternalIdentityService.class, mock(ExternalIdentityService.class));
        bean(InboxMessageService.class, mock(InboxMessageService.class));
        bean(PermissionService.class, permissionService);
        bean(UserAccountExtension.class, accountExtension);
        bean(LdapConfigService.class, ldapConfigService);
        bean(LdapAuthenticator.class, mock(LdapAuthenticator.class));
        ctx.register(UserController.class, RoleController.class, TwoFactorAdminController.class, LdapController.class);
        ctx.scan("com.opsflow.web.security");
        ctx.refresh();

        userController = ctx.getBean(UserController.class);
        roleController = ctx.getBean(RoleController.class);
        twoFactorAdminController = ctx.getBean(TwoFactorAdminController.class);
        ldapController = ctx.getBean(LdapController.class);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        if (ctx != null) {
            ctx.close();
        }
    }

    // ---------- 复现：修复前这些操作都会成功 ----------

    @Test
    void userManagerCannotGrantAdminToSelf() {
        loginAs(U_USER_ADMIN);
        UserDTO req = new UserDTO();
        req.setRoleIds(Arrays.asList(R_USER_ADMIN, R_ADMIN));
        assertThrows(AccessDeniedException.class, () -> userController.updateUser(U_USER_ADMIN, req));
        verify(userRoleMapper, never()).insert(any(UserRole.class));
        verify(userRoleMapper, never()).deleteByUserId(anyLong());
        verify(userMapper, never()).updateById(any(User.class));
    }

    @Test
    void userManagerCannotCreateUserWithRoleBeyondOwnPermissions() {
        loginAs(U_USER_ADMIN);
        UserDTO req = new UserDTO();
        req.setUsername("sock-puppet");
        req.setPassword("Passw0rd!x");
        req.setRoleIds(Collections.singletonList(R_ADMIN));
        assertThrows(AccessDeniedException.class, () -> userController.createUser(req));
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    void userManagerCannotChangeAdminPassword() {
        loginAs(U_USER_ADMIN);
        UserDTO req = new UserDTO();
        req.setPassword("Takeover-123!");
        assertThrows(AccessDeniedException.class, () -> userController.updateUser(U_ADMIN, req));
        verify(userMapper, never()).updateById(any(User.class));
    }

    @Test
    void userManagerCannotBindExternalIdentityToAdmin() {
        loginAs(U_USER_ADMIN);
        UserDTO req = new UserDTO();
        Map<String, Object> extra = new HashMap<>();
        extra.put("feishuUserId", "ou_attacker");
        req.setExtra(extra);
        assertThrows(AccessDeniedException.class, () -> userController.updateUser(U_ADMIN, req));
        verify(accountExtension, never()).afterSave(any(User.class), any(UserDTO.class));
    }

    @Test
    void userManagerCannotDeleteAdmin() {
        user(2L, "admin2", R_ADMIN);
        loginAs(U_USER_ADMIN);
        assertThrows(AccessDeniedException.class, () -> userController.deleteUser(2L));
        verify(userMapper, never()).deleteById(anyLong());
    }

    @Test
    void userManagerCannotResetAdminTwoFactor() {
        loginAs(U_USER_ADMIN);
        assertThrows(AccessDeniedException.class, () -> twoFactorAdminController.reset(U_ADMIN));
        verify(twoFactorService, never()).remove(anyLong());
    }

    @Test
    void roleManagerCannotAddWildcardToOwnRole() {
        loginAs(U_ROLE_ADMIN);
        RoleDTO req = new RoleDTO();
        req.setPermissionIds(Arrays.asList(P_ROLE_MANAGE, P_ALL));
        assertThrows(AccessDeniedException.class, () -> roleController.updateRole(R_ROLE_ADMIN, req));
        verify(rolePermissionMapper, never()).deleteByRoleId(anyLong());
    }

    @Test
    void roleManagerCannotCreateRoleBeyondOwnPermissions() {
        loginAs(U_ROLE_ADMIN);
        RoleDTO req = new RoleDTO();
        req.setName("后门");
        req.setCode("BACKDOOR");
        req.setPermissionIds(Collections.singletonList(P_SYSTEM_CONFIG));
        assertThrows(AccessDeniedException.class, () -> roleController.createRole(req));
        verify(roleMapper, never()).insert(any(Role.class));
    }

    @Test
    void roleManagerCannotEditRoleAboveOwnPermissions() {
        loginAs(U_ROLE_ADMIN);
        RoleDTO req = new RoleDTO();
        req.setName("改个名字");
        assertThrows(AccessDeniedException.class, () -> roleController.updateRole(R_CONFIG_ADMIN, req));
        verify(roleMapper, never()).updateById(any(Role.class));
    }

    @Test
    void configManagerCannotSetLdapDefaultRoleToAdmin() {
        when(roleMapper.selectCount(any(Wrapper.class))).thenReturn(1L);
        loginAs(U_CONFIG_ADMIN);
        Map<String, Object> body = new HashMap<>();
        body.put("defaultRole", "ADMIN");
        assertThrows(AccessDeniedException.class, () -> ldapController.saveConfig(body));
        verify(ldapConfigService, never()).save(anyMap());
    }

    @Test
    void permissionWritesRequireWildcard() throws Exception {
        for (String name : Arrays.asList("createPermission", "updatePermission", "deletePermission")) {
            Method m = Arrays.stream(PermissionController.class.getMethods())
                    .filter(x -> x.getName().equals(name)).findFirst().orElseThrow(IllegalStateException::new);
            RequiresPermission rp = m.getAnnotation(RequiresPermission.class);
            assertArrayEquals(new String[]{PermissionService.WILDCARD}, rp.value(), name + " 应只允许持有 * 的人调用");
        }
        assertFalse(new PermissionServiceImpl().hasAnyPermission(
                Collections.singletonList("permission:manage"), PermissionService.WILDCARD));
    }

    // ---------- 放行：修复前后都应成功 ----------

    @Test
    void wildcardHolderCanDoEverything() {
        loginAs(U_ADMIN);
        UserDTO grant = new UserDTO();
        grant.setRoleIds(Arrays.asList(R_USER_ADMIN, R_ADMIN));
        assertDoesNotThrow(() -> userController.updateUser(U_USER_ADMIN, grant));

        UserDTO pwd = new UserDTO();
        pwd.setPassword("Another-Pass-1!");
        assertDoesNotThrow(() -> userController.updateUser(U_VIEWER, pwd));
        assertDoesNotThrow(() -> twoFactorAdminController.reset(U_USER_ADMIN));

        RoleDTO role = new RoleDTO();
        role.setPermissionIds(Arrays.asList(P_ROLE_MANAGE, P_ALL));
        assertDoesNotThrow(() -> roleController.updateRole(R_ROLE_ADMIN, role));

        when(roleMapper.selectCount(any(Wrapper.class))).thenReturn(1L);
        Map<String, Object> body = new HashMap<>();
        body.put("defaultRole", "ADMIN");
        assertDoesNotThrow(() -> ldapController.saveConfig(body));
    }

    @Test
    void userManagerWithViewerPermissionsCanGrantViewerAndManageViewers() {
        loginAs(U_USER_ADMIN_PLUS);
        UserDTO create = new UserDTO();
        create.setUsername("new-viewer");
        create.setPassword("Passw0rd!x");
        create.setRoleIds(Collections.singletonList(R_VIEWER));
        assertDoesNotThrow(() -> userController.createUser(create));

        UserDTO pwd = new UserDTO();
        pwd.setPassword("Viewer-Pass-1!");
        assertDoesNotThrow(() -> userController.updateUser(U_VIEWER, pwd));
        assertDoesNotThrow(() -> twoFactorAdminController.reset(U_VIEWER));
    }

    @Test
    void existingSelfDisableGuardStillApplies() {
        loginAs(U_ADMIN);
        user(3L, "other-admin-less", R_VIEWER);
        UserDTO req = new UserDTO();
        req.setStatus(0);
        BusinessException e = assertThrows(BusinessException.class, () -> userController.updateUser(U_ADMIN, req));
        assertEquals("不能禁用自己的账号", e.getMessage());
    }

    @Test
    void unchangedLdapDefaultRoleDoesNotBlockSavingOtherFields() {
        savedLdap.setDefaultRole("ADMIN");
        when(roleMapper.selectCount(any(Wrapper.class))).thenReturn(1L);
        loginAs(U_CONFIG_ADMIN);
        Map<String, Object> body = new HashMap<>();
        body.put("defaultRole", "ADMIN");
        body.put("url", "ldap://ldap.example.test:389");
        assertDoesNotThrow(() -> ldapController.saveConfig(body));
    }

    /** 默认角色校验抽到 GrantGuard（LDAP 和企业版飞书自动建号共用）：不存在的角色照旧拒绝 */
    @Test
    void unknownDefaultRoleIsRejectedByTheSharedCheck() {
        when(roleMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        loginAs(U_ADMIN);
        BusinessException e = assertThrows(BusinessException.class,
                () -> ctx.getBean(GrantGuard.class).assertDefaultRoleAllowed("NOPE", "VIEWER"));
        assertEquals("默认角色不存在: NOPE", e.getMessage());
        assertDoesNotThrow(() -> ctx.getBean(GrantGuard.class).assertDefaultRoleAllowed(" ", "VIEWER"));
    }

    // ---------- 修复后补充：提示、列表标记和边界 ----------

    @Test
    void denialMessageNamesRoleAndMissingPermissions() {
        loginAs(U_USER_ADMIN);
        UserDTO req = new UserDTO();
        req.setRoleIds(Collections.singletonList(R_DEVELOPER));
        AccessDeniedException e = assertThrows(AccessDeniedException.class,
                () -> userController.updateUser(U_VIEWER, req));
        assertEquals("不能管理权限超出自己范围的账号：缺少「查看流水线」权限", e.getMessage());

        loginAs(U_USER_ADMIN_PLUS);
        e = assertThrows(AccessDeniedException.class, () -> userController.updateUser(U_VIEWER, req));
        assertEquals("不能授予超出自己权限范围的角色「开发者」：缺少「运行流水线」权限", e.getMessage());
    }

    @Test
    void roleListMarksWhichRolesTheOperatorCanGrant() {
        when(roleMapper.selectList(any(Wrapper.class))).thenAnswer(i -> new ArrayList<>(roles.values()));
        loginAs(U_USER_ADMIN_PLUS);
        Map<Long, Boolean> grantable = roleController.listRoles().stream()
                .collect(Collectors.toMap(RoleDTO::getId, RoleDTO::getGrantable));
        assertEquals(Boolean.TRUE, grantable.get(R_VIEWER));
        assertEquals(Boolean.TRUE, grantable.get(R_USER_ADMIN_PLUS));
        assertEquals(Boolean.FALSE, grantable.get(R_ADMIN));
        assertEquals(Boolean.FALSE, grantable.get(R_DEVELOPER));

        loginAs(U_ADMIN);
        assertTrue(roleController.listRoles().stream().allMatch(RoleDTO::getGrantable));
    }

    @Test
    void disabledPermissionInTargetRoleStillCounts() {
        permissions.get(P_SYSTEM_CONFIG).setStatus(0);
        loginAs(U_USER_ADMIN_PLUS);
        UserDTO req = new UserDTO();
        req.setRoleIds(Collections.singletonList(R_CONFIG_ADMIN));
        assertThrows(AccessDeniedException.class, () -> userController.updateUser(U_VIEWER, req));
    }

    @Test
    void keepingOrRemovingOwnRolesIsAllowedAndUnknownRolesAreIgnored() {
        loginAs(U_USER_ADMIN);
        UserDTO keep = new UserDTO();
        keep.setRoleIds(Collections.singletonList(R_USER_ADMIN));
        assertDoesNotThrow(() -> userController.updateUser(U_USER_ADMIN, keep));

        loginAs(U_USER_ADMIN_PLUS);
        UserDTO unknown = new UserDTO();
        unknown.setRoleIds(Collections.singletonList(999L));
        assertDoesNotThrow(() -> userController.updateUser(U_VIEWER, unknown));
        UserDTO none = new UserDTO();
        none.setRoleIds(Collections.emptyList());
        assertDoesNotThrow(() -> userController.updateUser(U_VIEWER, none));
    }

    @Test
    void operatorWithoutAnyPermissionCannotGrantOrManage() {
        user(300L, "nobody");
        loginAs(300L);
        UserDTO req = new UserDTO();
        req.setRoleIds(Collections.singletonList(R_VIEWER));
        assertThrows(AccessDeniedException.class, () -> userController.updateUser(U_VIEWER, req));
        assertThrows(AccessDeniedException.class, () -> twoFactorAdminController.reset(U_VIEWER));
    }

    @Test
    void roleManagerCanStillShrinkOwnRole() {
        loginAs(U_ROLE_ADMIN);
        RoleDTO req = new RoleDTO();
        req.setPermissionIds(Collections.singletonList(P_ROLE_MANAGE));
        assertDoesNotThrow(() -> roleController.updateRole(R_ROLE_ADMIN, req));
    }

    // ---------- 假数据 ----------

    <T> void bean(Class<T> type, T instance) {
        ctx.getBeanFactory().registerSingleton(type.getName(), instance);
    }

    void loginAs(long userId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.getSession(true).setAttribute("userId", userId);
        request.getSession().setAttribute("user", users.get(userId).getUsername());
        request.getSession().setAttribute("authenticated", true);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    Set<String> codesOfUser(long userId) {
        Set<String> codes = new LinkedHashSet<>();
        for (Long rid : userRoles.getOrDefault(userId, Collections.emptyList())) {
            for (Long pid : rolePermissions.getOrDefault(rid, Collections.emptyList())) {
                codes.add(permissions.get(pid).getCode());
            }
        }
        return codes;
    }

    void permission(long id, String code, String name) {
        Permission p = new Permission();
        p.setId(id);
        p.setCode(code);
        p.setName(name);
        p.setStatus(1);
        permissions.put(id, p);
    }

    void role(long id, String code, String name, Long... permissionIds) {
        Role r = new Role();
        r.setId(id);
        r.setCode(code);
        r.setName(name);
        r.setStatus(1);
        roles.put(id, r);
        rolePermissions.put(id, Arrays.asList(permissionIds));
    }

    void user(long id, String username, Long... roleIds) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        u.setStatus(1);
        u.setSource("local");
        users.put(id, u);
        userRoles.put(id, Arrays.asList(roleIds));
    }

    static <T> List<T> byIds(Map<Long, T> table, Collection<?> ids) {
        return ids.stream().map(id -> table.get(((Number) id).longValue()))
                .filter(java.util.Objects::nonNull).collect(Collectors.toList());
    }
}
