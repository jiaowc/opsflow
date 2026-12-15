package com.opsflow.integration.radius;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.opsflow.common.crypto.SecretCipher;
import com.opsflow.common.util.PasswordHasher;
import com.opsflow.dao.mapper.RoleMapper;
import com.opsflow.dao.mapper.UserMapper;
import com.opsflow.dao.mapper.UserRoleMapper;
import com.opsflow.dao.model.Role;
import com.opsflow.dao.model.User;
import com.opsflow.integration.ldap.LdapConfigService;
import com.opsflow.integration.ldap.LdapLoginService;
import com.opsflow.service.PermissionService;
import com.opsflow.service.account.ExternalAccountProvisioner;
import com.opsflow.web.controller.AuthController;
import com.opsflow.web.security.LoginAttemptGuard;
import com.opsflow.web.security.LoginSessionBinder;
import com.opsflow.web.security.SessionAccountChecker;
import com.opsflow.web.security.SessionPermissionResolver;
import com.opsflow.web.security.TwoFactorLoginGate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 登录流程测试的公共装配：真实的 AuthController + LdapLoginService + RadiusLoginService，
 * 用户表、角色表用内存替身，配置用内存 system_config，RADIUS 用 {@link FakeRadiusServer}。
 */
public class LoginFlowFixture implements AutoCloseable {

    public static final String SECRET = "radius-secret-0123456789";

    public FakeRadiusServer radius;
    public AuthController controller;
    public RadiusConfigService radiusConfig;
    public final List<User> users = new ArrayList<>();
    private final AtomicLong ids = new AtomicLong(100);
    public UserRoleMapper userRoleMapper;
    public LoginAttemptGuard guard;
    public MockHttpServletRequest lastRequest;
    public LdapConfigService ldapConfig;

    /** 测试类的 @BeforeAll / @AfterAll 里调用：换一把临时主密钥 */
    public static void useTestKey(boolean on) {
        byte[] key = null;
        if (on) {
            key = new byte[32];
            new SecureRandom().nextBytes(key);
        }
        ReflectionTestUtils.invokeMethod(SecretCipher.class, "useKeyForTest", (Object) key);
    }

    /** 登录流程里等 RADIUS 应答的时间，见构造方法 */
    static final int LOGIN_TIMEOUT_MS = 500;

    public LoginFlowFixture() throws Exception {
        radius = new FakeRadiusServer(SECRET).user("rita", "rita-pass").user("alice", "radius-alice");
        InMemorySystemConfig config = new InMemorySystemConfig();
        radiusConfig = new RadiusConfigService();
        ReflectionTestUtils.setField(radiusConfig, "systemConfigService", config);
        ldapConfig = new LdapConfigService();
        ReflectionTestUtils.setField(ldapConfig, "systemConfigService", config);

        UserMapper userMapper = mock(UserMapper.class);
        when(userMapper.selectOne(any())).thenAnswer(inv -> findUser(inv.getArgument(0)));
        when(userMapper.insert(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(ids.incrementAndGet());
            users.add(u);
            return 1;
        });
        when(userMapper.updateById(any(User.class))).thenReturn(1);
        RoleMapper roleMapper = mock(RoleMapper.class);
        Role viewer = new Role();
        viewer.setId(4L);
        viewer.setCode("VIEWER");
        viewer.setStatus(1);
        when(roleMapper.selectOne(any())).thenReturn(viewer);
        userRoleMapper = mock(UserRoleMapper.class);
        ExternalAccountProvisioner accounts = new ExternalAccountProvisioner();
        ReflectionTestUtils.setField(accounts, "userMapper", userMapper);
        ReflectionTestUtils.setField(accounts, "roleMapper", roleMapper);
        ReflectionTestUtils.setField(accounts, "userRoleMapper", userRoleMapper);

        RadiusLoginService radiusLogin = new RadiusLoginService();
        // 登录时读到的超时按 enableRadius 写的 500 毫秒算：保存时会被抬到下限 2000 毫秒，服务器不应答的用例每次登录要白等 2 秒。
        // 只换登录用的这一份，配置页的读写（RadiusControllerTest 等）照常走 radiusConfig
        RadiusConfigService loginConfig = new RadiusConfigService() {
            @Override
            public RadiusSettings load() {
                RadiusSettings settings = super.load();
                ReflectionTestUtils.setField(settings, "timeoutMs", LOGIN_TIMEOUT_MS);
                return settings;
            }
        };
        ReflectionTestUtils.setField(loginConfig, "systemConfigService", config);
        ReflectionTestUtils.setField(radiusLogin, "radiusConfigService", loginConfig);
        ReflectionTestUtils.setField(radiusLogin, "radiusAuthenticator", new RadiusAuthenticator());
        ReflectionTestUtils.setField(radiusLogin, "userMapper", userMapper);
        ReflectionTestUtils.setField(radiusLogin, "accountProvisioner", accounts);

        LdapLoginService ldapLogin = new LdapLoginService();
        ReflectionTestUtils.setField(ldapLogin, "ldapConfigService", ldapConfig);
        ReflectionTestUtils.setField(ldapLogin, "ldapAuthenticator", new com.opsflow.integration.ldap.LdapAuthenticator());
        ReflectionTestUtils.setField(ldapLogin, "userMapper", userMapper);
        ReflectionTestUtils.setField(ldapLogin, "accountProvisioner", accounts);

        PermissionService permissionService = mock(PermissionService.class);
        when(permissionService.listRoleCodesByUserId(anyLong())).thenReturn(Collections.emptyList());
        when(permissionService.listPermissionCodesByUserId(anyLong())).thenReturn(Collections.emptyList());
        guard = new LoginAttemptGuard();
        controller = new AuthController();
        ReflectionTestUtils.setField(controller, "userMapper", userMapper);
        ReflectionTestUtils.setField(controller, "loginAttemptGuard", guard);
        ReflectionTestUtils.setField(controller, "sessionPermissionResolver", mock(SessionPermissionResolver.class));
        LoginSessionBinder binder = new LoginSessionBinder();
        ReflectionTestUtils.setField(binder, "sessionPermissionResolver", mock(SessionPermissionResolver.class));
        SessionAccountChecker checker = new SessionAccountChecker();
        ReflectionTestUtils.setField(checker, "userMapper", userMapper);
        ReflectionTestUtils.setField(binder, "sessionAccountChecker", checker);
        ReflectionTestUtils.setField(controller, "sessionAccountChecker", checker);
        ReflectionTestUtils.setField(controller, "twoFactorService", new com.opsflow.service.impl.TwoFactorTestSupport().service);
        TwoFactorLoginGate gate = new TwoFactorLoginGate();
        ReflectionTestUtils.setField(gate, "permissionService", permissionService);
        ReflectionTestUtils.setField(gate, "loginSessionBinder", binder);
        ReflectionTestUtils.setField(gate, "twoFactorService", ReflectionTestUtils.getField(controller, "twoFactorService"));
        ReflectionTestUtils.setField(controller, "twoFactorLoginGate", gate);
        ReflectionTestUtils.setField(controller, "ldapLoginService", ldapLogin);
        ReflectionTestUtils.setField(controller, "radiusLoginService", radiusLogin);

        enableRadius(radius.port());
    }

    @Override
    public void close() {
        radius.close();
    }

    public void enableRadius(int... ports) {
        Map<String, Object> form = new HashMap<>();
        form.put("enabled", true);
        List<Map<String, Object>> servers = new ArrayList<>();
        for (int port : ports) {
            servers.add(RadiusConfigServiceTest.server("127.0.0.1", port, SECRET));
        }
        form.put("servers", servers);
        form.put("timeoutMs", 500);
        form.put("retries", 0);
        radiusConfig.save(form);
    }

    public void set(String key, Object value) {
        Map<String, Object> form = new HashMap<>();
        form.put(key, value);
        radiusConfig.save(form);
    }

    private User findUser(Wrapper<User> wrapper) {
        com.baomidou.mybatisplus.core.conditions.AbstractWrapper<?, ?, ?> w =
                (com.baomidou.mybatisplus.core.conditions.AbstractWrapper<?, ?, ?>) wrapper;
        w.getSqlSegment();
        String name = String.valueOf(w.getParamNameValuePairs().values().iterator().next()).toLowerCase(Locale.ROOT);
        return users.stream().filter(u -> u.getUsername().toLowerCase(Locale.ROOT).equals(name)).findFirst().orElse(null);
    }

    public User localUser(String username, String password, String source, int status) {
        User u = new User();
        u.setId(ids.incrementAndGet());
        u.setUsername(username);
        u.setPassword(PasswordHasher.hash(password));
        u.setSource(source);
        u.setStatus(status);
        users.add(u);
        return u;
    }

    public Map<String, Object> login(String username, String password) {
        Map<String, String> body = new HashMap<>();
        body.put("username", username);
        body.put("password", password);
        lastRequest = new MockHttpServletRequest();
        return controller.login(body, lastRequest);
    }

}
