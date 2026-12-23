package com.opsflow.web.security;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.opsflow.common.exception.AccessDeniedException;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.PermissionMapper;
import com.opsflow.dao.mapper.RoleMapper;
import com.opsflow.dao.mapper.RolePermissionMapper;
import com.opsflow.dao.mapper.UserRoleMapper;
import com.opsflow.dao.model.Permission;
import com.opsflow.dao.model.Role;
import com.opsflow.service.PermissionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.http.HttpSession;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 授予角色、修改角色权限、管理他人账号时的权限范围校验：只能授予、管理不超过自己权限范围的对象。
 * <ul>
 *   <li>持有 {@code *} 的人不受限；</li>
 *   <li>其他人：被授予角色的权限码、被修改角色原有和新的权限码、被管理账号当前的权限码，都必须在自己的有效权限之内；</li>
 *   <li>目标角色和账号的权限码按 role_permission 全量计算，不看角色、权限是否停用，停用的高权限角色重新启用后不能成为后门；</li>
 *   <li>操作人的权限每次实时查库，不用会话里的缓存。</li>
 * </ul>
 * 越权时抛 {@link AccessDeniedException}（HTTP 403），提示里列出缺少的权限。
 */
@Component
public class GrantGuard {

    /** 提示里最多列几个缺少的权限 */
    private static final int MAX_LISTED = 3;

    @Autowired
    private PermissionService permissionService;

    @Autowired
    private RoleMapper roleMapper;

    @Autowired
    private UserRoleMapper userRoleMapper;

    @Autowired
    private RolePermissionMapper rolePermissionMapper;

    @Autowired
    private PermissionMapper permissionMapper;

    /** 当前操作人的有效权限码；没有登录态时为空集 */
    public Set<String> operatorPermissions() {
        Long userId = currentUserId();
        if (userId == null) {
            return Collections.emptySet();
        }
        Set<String> codes = new LinkedHashSet<>();
        for (String code : permissionService.listPermissionCodesByUserId(userId)) {
            if (StringUtils.hasText(code)) {
                codes.add(code.trim());
            }
        }
        return codes;
    }

    /** 拥有 ops 的人能否授予这组权限码 */
    public static boolean canGrant(Set<String> ops, Collection<String> codes) {
        return missing(ops, codes).isEmpty();
    }

    /** 授予角色（新建用户、给用户加角色）：每个角色的权限码都要在操作人权限之内 */
    public void assertCanGrantRoles(Collection<Long> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) {
            return;
        }
        Set<String> ops = operatorPermissions();
        if (ops.contains(PermissionService.WILDCARD)) {
            return;
        }
        for (Long roleId : new LinkedHashSet<>(roleIds)) {
            Set<String> miss = missing(ops, roleCodes(roleId));
            if (!miss.isEmpty()) {
                throw deny("不能授予超出自己权限范围的角色「" + roleName(roleId) + "」", miss);
            }
        }
    }

    /** 按角色代码授予（首次登录自动建号的默认角色）；角色不存在时不在这里处理 */
    public void assertCanGrantRoleCode(String roleCode) {
        if (!StringUtils.hasText(roleCode)) {
            return;
        }
        Role role = roleMapper.selectOne(new QueryWrapper<Role>().eq("code", roleCode.trim()).last("LIMIT 1"));
        if (role != null) {
            assertCanGrantRoles(Collections.singletonList(role.getId()));
        }
    }

    /**
     * 保存「首次登录自动建号的默认角色」（LDAP、企业版单点登录共用）：角色代码为空表示不分配，直接放行；
     * 角色必须存在；和当前已保存的值不同时，只能选不超出自己权限范围的角色（没变时照常保存其他字段）。
     *
     * @param roleCode        本次提交的角色代码
     * @param currentRoleCode 当前生效的角色代码（没保存过时传默认值），可为 null
     */
    public void assertDefaultRoleAllowed(String roleCode, String currentRoleCode) {
        if (!StringUtils.hasText(roleCode)) {
            return;
        }
        String code = roleCode.trim();
        Long n = roleMapper.selectCount(new QueryWrapper<Role>().eq("code", code));
        if (n == null || n == 0) {
            throw new BusinessException("默认角色不存在: " + code);
        }
        if (currentRoleCode == null || !currentRoleCode.trim().equalsIgnoreCase(code)) {
            assertCanGrantRoleCode(code);
        }
    }

    /** 修改、删除他人账号、重置他人两步验证：对方当前的权限码要在操作人权限之内；操作自己不受这条限制 */
    public void assertCanManageUser(Long userId) {
        if (userId == null || userId.equals(currentUserId())) {
            return;
        }
        Set<String> ops = operatorPermissions();
        if (ops.contains(PermissionService.WILDCARD)) {
            return;
        }
        Set<String> codes = new LinkedHashSet<>();
        List<Long> roleIds = userRoleMapper.selectRoleIdsByUserId(userId);
        if (roleIds != null) {
            for (Long roleId : roleIds) {
                codes.addAll(roleCodes(roleId));
            }
        }
        Set<String> miss = missing(ops, codes);
        if (!miss.isEmpty()) {
            throw deny("不能管理权限超出自己范围的账号", miss);
        }
    }

    /** 新建角色、修改角色的权限：新的权限码要在操作人权限之内 */
    public void assertCanGrantPermissions(Collection<Long> permissionIds) {
        if (permissionIds == null || permissionIds.isEmpty()) {
            return;
        }
        Set<String> ops = operatorPermissions();
        if (ops.contains(PermissionService.WILDCARD)) {
            return;
        }
        Set<String> miss = missing(ops, permissionCodes(permissionIds));
        if (!miss.isEmpty()) {
            throw deny("不能给角色加入自己没有的权限", miss);
        }
    }

    /** 修改、删除角色：角色原有的权限码要在操作人权限之内 */
    public void assertCanManageRole(Long roleId) {
        if (roleId == null) {
            return;
        }
        Set<String> ops = operatorPermissions();
        if (ops.contains(PermissionService.WILDCARD)) {
            return;
        }
        Set<String> miss = missing(ops, roleCodes(roleId));
        if (!miss.isEmpty()) {
            throw deny("不能修改超出自己权限范围的角色「" + roleName(roleId) + "」", miss);
        }
    }

    /** 角色的全部权限码（不看停用状态） */
    private Set<String> roleCodes(Long roleId) {
        if (roleId == null) {
            return Collections.emptySet();
        }
        List<Long> permissionIds = rolePermissionMapper.selectPermissionIdsByRoleId(roleId);
        return permissionCodes(permissionIds);
    }

    private Set<String> permissionCodes(Collection<Long> permissionIds) {
        Set<String> codes = new LinkedHashSet<>();
        if (permissionIds == null || permissionIds.isEmpty()) {
            return codes;
        }
        for (Permission p : permissionMapper.selectBatchIds(new LinkedHashSet<>(permissionIds))) {
            if (p != null && StringUtils.hasText(p.getCode())) {
                codes.add(p.getCode().trim());
            }
        }
        return codes;
    }

    private String roleName(Long roleId) {
        Role role = roleMapper.selectById(roleId);
        if (role == null) {
            return String.valueOf(roleId);
        }
        return StringUtils.hasText(role.getName()) ? role.getName() : role.getCode();
    }

    /** required 里不在 ops 中的权限码；ops 含 * 时为空 */
    static Set<String> missing(Set<String> ops, Collection<String> required) {
        Set<String> miss = new TreeSet<>();
        if (required == null || ops.contains(PermissionService.WILDCARD)) {
            return miss;
        }
        for (String code : required) {
            if (StringUtils.hasText(code) && !ops.contains(code.trim())) {
                miss.add(code.trim());
            }
        }
        return miss;
    }

    private AccessDeniedException deny(String what, Set<String> missingCodes) {
        Map<String, String> names = new HashMap<>();
        for (Permission p : permissionMapper.selectList(new QueryWrapper<Permission>().in("code", missingCodes))) {
            if (p != null && p.getCode() != null && StringUtils.hasText(p.getName())) {
                names.put(p.getCode().trim(), p.getName().trim());
            }
        }
        StringBuilder sb = new StringBuilder(what).append("：缺少");
        int listed = 0;
        for (String code : missingCodes) {
            if (listed == MAX_LISTED) {
                break;
            }
            sb.append("「").append(names.getOrDefault(code, code)).append("」");
            listed++;
        }
        if (missingCodes.size() > MAX_LISTED) {
            sb.append("等 ").append(missingCodes.size()).append(" 项权限");
        } else {
            sb.append("权限");
        }
        return new AccessDeniedException(sb.toString());
    }

    private static Long currentUserId() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (!(attrs instanceof ServletRequestAttributes)) {
            return null;
        }
        HttpSession session = ((ServletRequestAttributes) attrs).getRequest().getSession(false);
        Object userId = session != null ? session.getAttribute("userId") : null;
        return userId instanceof Long ? (Long) userId : null;
    }
}
