package com.opsflow.web.controller;

import com.opsflow.api.dto.UserDTO;
import com.opsflow.dao.mapper.ProjectMapper;
import com.opsflow.dao.mapper.ProjectMemberMapper;
import com.opsflow.dao.mapper.RoleMapper;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.mapper.UserRoleMapper;
import com.opsflow.dao.model.User;
import com.opsflow.service.ExternalIdentityService;
import com.opsflow.service.InboxMessageService;
import com.opsflow.service.TwoFactorService;
import com.opsflow.spi.UserAccountExtension;
import com.opsflow.web.security.AdminGuard;
import com.opsflow.web.security.GrantGuard;
import com.opsflow.web.security.SessionAccountChecker;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.ArrayList;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 直接 new 出 {@link UserController}，依赖全部换成 mock：删改用户的用例（core 和企业版）共用。
 * <p>用完要调 {@link #logout()} 清掉模拟的登录会话。</p>
 */
public final class UserControllerTestSupport {

    public final UserMapper userMapper = mock(UserMapper.class);
    public final SessionAccountChecker sessionAccountChecker = mock(SessionAccountChecker.class);
    public final InboxMessageService inboxMessageService = mock(InboxMessageService.class);
    public final List<UserAccountExtension> extensions = new ArrayList<>();
    public final UserController controller = new UserController();
    public MockHttpServletRequest request;

    public UserControllerTestSupport() {
        ReflectionTestUtils.setField(controller, "userMapper", userMapper);
        ReflectionTestUtils.setField(controller, "roleMapper", mock(RoleMapper.class));
        ReflectionTestUtils.setField(controller, "userRoleMapper", mock(UserRoleMapper.class));
        ReflectionTestUtils.setField(controller, "projectMemberMapper", mock(ProjectMemberMapper.class));
        ReflectionTestUtils.setField(controller, "projectMapper", mock(ProjectMapper.class));
        ReflectionTestUtils.setField(controller, "grantGuard", mock(GrantGuard.class));
        ReflectionTestUtils.setField(controller, "adminGuard", mock(AdminGuard.class));
        ReflectionTestUtils.setField(controller, "sessionAccountChecker", sessionAccountChecker);
        ReflectionTestUtils.setField(controller, "twoFactorService", mock(TwoFactorService.class));
        ReflectionTestUtils.setField(controller, "externalIdentityService", mock(ExternalIdentityService.class));
        ReflectionTestUtils.setField(controller, "accountExtensions", extensions);
        if (ReflectionUtils.findField(UserController.class, "inboxMessageService") != null) {
            ReflectionTestUtils.setField(controller, "inboxMessageService", inboxMessageService);
        }
        // 用户名查重一律没有冲突
        when(userMapper.selectCount(any())).thenReturn(0L);
    }

    /** 登记一个用户：selectById 每次返回新对象，和真实查库一样不共享实例 */
    public UserControllerTestSupport givenUser(long id, String username) {
        when(userMapper.selectById(id)).thenAnswer(i -> user(id, username));
        return this;
    }

    /** 以某个用户的身份登录（会话里有 userId 和 user） */
    public UserControllerTestSupport loginAs(long id, String username) {
        request = new MockHttpServletRequest();
        request.getSession().setAttribute("userId", id);
        request.getSession().setAttribute("user", username);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        return this;
    }

    public void logout() {
        RequestContextHolder.resetRequestAttributes();
    }

    /** 只改用户名的请求 */
    public static UserDTO rename(String username) {
        UserDTO req = new UserDTO();
        req.setUsername(username);
        return req;
    }

    public static User user(long id, String username) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        u.setStatus(1);
        return u;
    }
}
