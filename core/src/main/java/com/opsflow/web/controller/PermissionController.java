package com.opsflow.web.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.opsflow.common.exception.NotFoundException;
import com.opsflow.api.dto.PermissionDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.util.RequiredFields;
import com.opsflow.common.util.StatusFlag;
import com.opsflow.dao.mapper.PermissionMapper;
import com.opsflow.dao.mapper.RolePermissionMapper;
import com.opsflow.dao.model.Permission;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;
import com.opsflow.service.PermissionService;
import com.opsflow.web.security.RequiresPermission;

/**
 * 权限管理控制器。增删改权限码只允许持有「全部权限 *」的人：改动权限码等于改动所有角色的权限，
 * 不能交给只持有 permission:manage 的人（否则可把自己已有的权限码改成别的接口要求的权限码）。
 */
@RestController
@RequestMapping("/api/permission")
public class PermissionController {

    private static final String WILDCARD_NAME = "内置的「全部权限 *」";

    @Autowired
    private PermissionMapper permissionMapper;

    @Autowired
    private RolePermissionMapper rolePermissionMapper;

    /**
     * 获取权限列表
     */
    @RequiresPermission({"permission:manage", "role:manage"})
    @GetMapping("/list")
    public List<PermissionDTO> listPermissions() {
        QueryWrapper<Permission> wrapper = new QueryWrapper<>();
        wrapper.orderByAsc("parent_id", "id");
        
        List<Permission> permissions = permissionMapper.selectList(wrapper);
        return permissions.stream().map(this::getPermissionDTO).collect(Collectors.toList());
    }

    /**
     * 获取权限树（按父子关系组织）
     */
    @RequiresPermission({"permission:manage", "role:manage"})
    @GetMapping("/tree")
    public List<PermissionDTO> getPermissionTree() {
        QueryWrapper<Permission> wrapper = new QueryWrapper<>();
        wrapper.eq("status", 1);
        wrapper.orderByAsc("parent_id", "id");
        
        List<Permission> permissions = permissionMapper.selectList(wrapper);
        List<PermissionDTO> allDTOs = permissions.stream().map(this::getPermissionDTO).collect(Collectors.toList());
        
        // 构建权限树
        return buildPermissionTree(allDTOs, 0L);
    }

    /**
     * 获取权限详情
     */
    @RequiresPermission("permission:manage")
    @GetMapping("/{id}")
    public PermissionDTO getPermission(@PathVariable Long id) {
        Permission permission = permissionMapper.selectById(id);
        if (permission == null) {
            throw new NotFoundException("权限不存在");
        }
        return getPermissionDTO(permission);
    }

    /**
     * 创建权限
     */
    @RequiresPermission(PermissionService.WILDCARD)
    @PostMapping("/create")
    public PermissionDTO createPermission(@RequestBody PermissionDTO request) {
        request.setName(RequiredFields.requireText(request.getName(), "权限名称"));
        request.setCode(RequiredFields.requireText(request.getCode(), "权限代码"));
        // 检查权限代码是否已存在
        QueryWrapper<Permission> wrapper = new QueryWrapper<>();
        wrapper.eq("code", request.getCode());
        if (permissionMapper.selectCount(wrapper) > 0) {
            throw new BusinessException("权限代码已存在");
        }
        
        Permission permission = new Permission();
        BeanUtils.copyProperties(request, permission, "id", "children");
        
        if (permission.getParentId() == null) {
            permission.setParentId(0L);
        }
        
        permission.setStatus(StatusFlag.enabledUnlessDisabled(request.getStatus()));
        permission.setCreateTime(LocalDateTime.now());
        permission.setUpdateTime(LocalDateTime.now());
        
        permissionMapper.insert(permission);
        
        return getPermissionDTO(permission);
    }

    /**
     * 更新权限
     */
    @RequiresPermission(PermissionService.WILDCARD)
    @PutMapping("/{id}")
    public PermissionDTO updatePermission(@PathVariable Long id, @RequestBody PermissionDTO request) {
        Permission permission = permissionMapper.selectById(id);
        if (permission == null) {
            throw new NotFoundException("权限不存在");
        }
        // 名称、代码没带表示不改，带了空值拒绝
        request.setName(RequiredFields.optionalText(request.getName(), "权限名称"));
        request.setCode(RequiredFields.optionalText(request.getCode(), "权限代码"));
        if (PermissionService.WILDCARD.equals(permission.getCode())) {
            assertWildcardStaysUsable(request);
        }

        // 检查权限代码是否已被其他权限使用
        if (request.getCode() != null && !request.getCode().equals(permission.getCode())) {
            QueryWrapper<Permission> wrapper = new QueryWrapper<>();
            wrapper.eq("code", request.getCode());
            wrapper.ne("id", id);
            if (permissionMapper.selectCount(wrapper) > 0) {
                throw new BusinessException("权限代码已存在");
            }
        }
        
        BeanUtils.copyProperties(request, permission, "id", "children", "name", "code");
        if (request.getName() != null) {
            permission.setName(request.getName());
        }
        if (request.getCode() != null) {
            permission.setCode(request.getCode());
        }
        
        if (permission.getParentId() == null) {
            permission.setParentId(0L);
        }
        
        permission.setUpdateTime(LocalDateTime.now());
        permissionMapper.updateById(permission);
        
        return getPermissionDTO(permission);
    }

    /**
     * 删除权限
     */
    @RequiresPermission(PermissionService.WILDCARD)
    @DeleteMapping("/{id}")
    @Transactional(rollbackFor = Exception.class)
    public void deletePermission(@PathVariable Long id) {
        Permission permission = permissionMapper.selectById(id);
        if (permission == null) {
            throw new NotFoundException("权限不存在");
        }
        if (PermissionService.WILDCARD.equals(permission.getCode())) {
            throw new BusinessException(WILDCARD_NAME + "不能删除");
        }
        
        // 检查是否有子权限
        QueryWrapper<Permission> wrapper = new QueryWrapper<>();
        wrapper.eq("parent_id", id);
        if (permissionMapper.selectCount(wrapper) > 0) {
            throw new BusinessException("该权限下存在子权限，无法删除");
        }
        
        // 同时清掉角色里对它的引用
        rolePermissionMapper.deleteByPermissionId(id);
        permissionMapper.deleteById(id);
    }

    /** 「全部权限 *」是管理员的来源：代码不能改、不能停用，否则系统里可能不再有管理员；名称、描述、上级可以改 */
    private static void assertWildcardStaysUsable(PermissionDTO request) {
        if (request.getCode() != null && !PermissionService.WILDCARD.equals(request.getCode())) {
            throw new BusinessException(WILDCARD_NAME + "的代码不能修改");
        }
        if (request.getStatus() != null && request.getStatus() != 1) {
            throw new BusinessException(WILDCARD_NAME + "不能停用");
        }
    }

    /**
     * 构建权限树
     */
    private List<PermissionDTO> buildPermissionTree(List<PermissionDTO> allDTOs, Long parentId) {
        return allDTOs.stream()
            .filter(dto -> parentId.equals(dto.getParentId() == null ? 0L : dto.getParentId()))
            .peek(dto -> {
                List<PermissionDTO> children = buildPermissionTree(allDTOs, dto.getId());
                if (!children.isEmpty()) {
                    dto.setChildren(children);
                }
            })
            .collect(Collectors.toList());
    }

    /**
     * 转换为PermissionDTO
     */
    private PermissionDTO getPermissionDTO(Permission permission) {
        PermissionDTO dto = new PermissionDTO();
        BeanUtils.copyProperties(permission, dto);
        return dto;
    }
}


