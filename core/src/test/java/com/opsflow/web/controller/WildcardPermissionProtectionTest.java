package com.opsflow.web.controller;

import com.opsflow.api.dto.PermissionDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.PermissionMapper;
import com.opsflow.dao.mapper.RolePermissionMapper;
import com.opsflow.dao.model.Permission;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 「全部权限 *」不能被删除、停用或改代码，否则系统里可能不再有管理员（BP-06）；
 * 删除普通权限时，角色里对它的引用一并清除。
 */
class WildcardPermissionProtectionTest {

    private static final long WILDCARD_ID = 1L;
    private static final long NORMAL_ID = 30L;

    private final PermissionMapper permissionMapper = mock(PermissionMapper.class);
    private final RolePermissionMapper rolePermissionMapper = mock(RolePermissionMapper.class);
    private final PermissionController controller = new PermissionController();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(controller, "permissionMapper", permissionMapper);
        // 修复前控制器没有这个字段；有就注入
        if (ReflectionUtils.findField(PermissionController.class, "rolePermissionMapper") != null) {
            ReflectionTestUtils.setField(controller, "rolePermissionMapper", rolePermissionMapper);
        }
        when(permissionMapper.selectById(WILDCARD_ID)).thenAnswer(i -> permission(WILDCARD_ID, "*", "全部权限"));
        when(permissionMapper.selectById(NORMAL_ID)).thenAnswer(i -> permission(NORMAL_ID, "pipeline:view", "查看流水线"));
        when(permissionMapper.selectCount(any())).thenReturn(0L);
    }

    @Test
    void 删除全部权限被拒绝() {
        BusinessException e = assertThrows(BusinessException.class, () -> controller.deletePermission(WILDCARD_ID));
        assertTrue(e.getMessage().contains("全部权限"), e.getMessage());
        verify(permissionMapper, never()).deleteById(WILDCARD_ID);
    }

    @Test
    void 全部权限改代码被拒绝() {
        PermissionDTO req = new PermissionDTO();
        req.setCode("all");
        assertThrows(BusinessException.class, () -> controller.updatePermission(WILDCARD_ID, req));
        verify(permissionMapper, never()).updateById(any(Permission.class));
    }

    @Test
    void 全部权限停用被拒绝() {
        PermissionDTO req = new PermissionDTO();
        req.setStatus(0);
        assertThrows(BusinessException.class, () -> controller.updatePermission(WILDCARD_ID, req));
        verify(permissionMapper, never()).updateById(any(Permission.class));
    }

    @Test
    void 删除普通权限时清掉角色里的引用() {
        controller.deletePermission(NORMAL_ID);
        verify(permissionMapper).deleteById(NORMAL_ID);
        verify(rolePermissionMapper).deleteByPermissionId(NORMAL_ID);
    }

    @Test
    void 对照_全部权限改名称和描述照常可以() {
        PermissionDTO req = new PermissionDTO();
        req.setCode("*");
        req.setStatus(1);
        req.setName("超级权限");
        req.setDescription("说明");
        PermissionDTO saved = controller.updatePermission(WILDCARD_ID, req);
        assertEquals("超级权限", saved.getName());
        assertEquals("*", saved.getCode());
    }

    private static Permission permission(long id, String code, String name) {
        Permission p = new Permission();
        p.setId(id);
        p.setCode(code);
        p.setName(name);
        p.setStatus(1);
        p.setParentId(0L);
        return p;
    }
}
