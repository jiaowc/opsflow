package com.opsflow.spi;

import com.opsflow.api.dto.UserDTO;
import com.opsflow.dao.model.User;

import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * 用户管理的扩展：保存用户后处理扩展字段（如第三方账号绑定），返回用户详情前补充扩展字段；
 * 其他模块按用户名引用用户时（如企业版审批人），可以在删除前拒绝、改名后同步。可以有多个实现。
 */
public interface UserAccountExtension {

    /** 新建或修改用户、用户和角色都已写库之后调用；异常会让本次保存失败 */
    default void afterSave(User user, UserDTO request) {
    }

    /** 组装用户详情时调用，可往 {@code dto} 里补字段 */
    default void decorate(User user, UserDTO dto) {
    }

    /**
     * 组装用户列表时调用一次，{@code users} 与 {@code dtos} 一一对应、顺序相同，可往各个 {@code dto} 里补字段。
     * 要查库的扩展应覆盖它、整页一次查完，不要按行查库；默认逐个调 {@link #decorate}（兼容只实现了 decorate 的扩展）。
     */
    default void decorateList(List<User> users, List<UserDTO> dtos) {
        for (int i = 0; i < users.size(); i++) {
            decorate(users.get(i), dtos.get(i));
        }
    }

    /** 删除用户前、任何删除动作之前调用；抛 {@code BusinessException} 就拒绝删除，提示原样返回给用户 */
    default void beforeDelete(User user) {
    }

    /**
     * 扩展额外登记的用户来源（小写，如单点登录自动创建的账号的来源）；内置的 local / ldap / radius / feishu 不用登记。
     * 添加、修改用户时只接受内置来源和这里登记的来源。
     */
    default Collection<String> userSources() {
        return Collections.emptyList();
    }

    /** 用户名改动写库之后调用，和改名在同一个事务里；{@code user} 里已是新名字，异常会让本次修改整体回滚 */
    default void afterRename(User user, String oldUsername) {
    }
}
