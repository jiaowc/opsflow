package com.opsflow.web.controller;

import com.opsflow.api.dto.PermissionDTO;
import com.opsflow.api.dto.RoleDTO;
import com.opsflow.api.dto.UserDTO;
import com.opsflow.dao.mapper.PermissionMapper;
import com.opsflow.dao.mapper.RoleMapper;
import com.opsflow.dao.mapper.RolePermissionMapper;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.mapper.UserRoleMapper;
import com.opsflow.dao.model.Permission;
import com.opsflow.dao.model.Role;
import com.opsflow.dao.model.User;
import com.opsflow.web.security.GrantGuard;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 新建用户、角色、权限时按请求里的 status 保存：传 0 建出停用的，不传默认启用。
 */
class CreateRespectStatusTest {

    private final UserMapper userMapper = mock(UserMapper.class);
    private final RoleMapper roleMapper = mock(RoleMapper.class);
    private final PermissionMapper permissionMapper = mock(PermissionMapper.class);
    private final UserRoleMapper userRoleMapper = mock(UserRoleMapper.class);
    private final RolePermissionMapper rolePermissionMapper = mock(RolePermissionMapper.class);
    private final GrantGuard grantGuard = mock(GrantGuard.class);

    @Test
    void 新建用户_传停用_保存为停用() {
        assertEquals(0, createUser(0));
    }

    @Test
    void 新建用户_不传状态_默认启用() {
        assertEquals(1, createUser(null));
    }

    @Test
    void 新建角色_传停用_保存为停用() {
        assertEquals(0, createRole(0));
    }

    @Test
    void 新建角色_不传状态_默认启用() {
        assertEquals(1, createRole(null));
    }

    @Test
    void 新建权限_传停用_保存为停用() {
        assertEquals(0, createPermission(0));
    }

    @Test
    void 新建权限_不传状态_默认启用() {
        assertEquals(1, createPermission(null));
    }

    @Test
    void 状态不是0或1时按启用保存() {
        assertEquals(1, createUser(5));
    }

    private Integer createUser(Integer status) {
        UserController controller = new UserController();
        ReflectionTestUtils.setField(controller, "userMapper", userMapper);
        ReflectionTestUtils.setField(controller, "roleMapper", roleMapper);
        ReflectionTestUtils.setField(controller, "userRoleMapper", userRoleMapper);
        ReflectionTestUtils.setField(controller, "grantGuard", grantGuard);
        when(userMapper.selectCount(any())).thenReturn(0L);
        UserDTO request = new UserDTO();
        request.setUsername("u1");
        request.setPassword("Passw0rd!x");
        request.setStatus(status);
        controller.createUser(request);
        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(saved.capture());
        return saved.getValue().getStatus();
    }

    private Integer createRole(Integer status) {
        RoleController controller = new RoleController();
        ReflectionTestUtils.setField(controller, "roleMapper", roleMapper);
        ReflectionTestUtils.setField(controller, "permissionMapper", permissionMapper);
        ReflectionTestUtils.setField(controller, "rolePermissionMapper", rolePermissionMapper);
        ReflectionTestUtils.setField(controller, "grantGuard", grantGuard);
        when(roleMapper.selectCount(any())).thenReturn(0L);
        RoleDTO request = new RoleDTO();
        request.setName("只读");
        request.setCode("viewer");
        request.setStatus(status);
        controller.createRole(request);
        ArgumentCaptor<Role> saved = ArgumentCaptor.forClass(Role.class);
        verify(roleMapper).insert(saved.capture());
        return saved.getValue().getStatus();
    }

    private Integer createPermission(Integer status) {
        PermissionController controller = new PermissionController();
        ReflectionTestUtils.setField(controller, "permissionMapper", permissionMapper);
        when(permissionMapper.selectCount(any())).thenReturn(0L);
        PermissionDTO request = new PermissionDTO();
        request.setName("查看流水线");
        request.setCode("pipeline:view2");
        request.setStatus(status);
        controller.createPermission(request);
        ArgumentCaptor<Permission> saved = ArgumentCaptor.forClass(Permission.class);
        verify(permissionMapper).insert(saved.capture());
        return saved.getValue().getStatus();
    }
}
