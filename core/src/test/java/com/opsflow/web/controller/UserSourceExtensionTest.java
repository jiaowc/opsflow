package com.opsflow.web.controller;

import com.opsflow.common.exception.BusinessException;
import com.opsflow.spi.UserAccountExtension;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 用户来源：内置 local / ldap / feishu，扩展可以通过 {@link UserAccountExtension#userSources()} 登记额外来源
 * （如企业版单点登录自动建号的账号）；没登记的来源仍然拒绝。
 */
class UserSourceExtensionTest {

    private static String normalize(UserControllerTestSupport support, String source) {
        return ReflectionTestUtils.invokeMethod(support.controller, "normalizeUserSource", source);
    }

    @Test
    void builtInSourcesStillWork() {
        UserControllerTestSupport support = new UserControllerTestSupport();
        assertEquals("local", normalize(support, "Local"));
        assertEquals("ldap", normalize(support, "ldap"));
        assertEquals("feishu", normalize(support, " feishu "));
    }

    @Test
    void extensionCanRegisterExtraSources() {
        UserControllerTestSupport support = new UserControllerTestSupport();
        support.extensions.add(new UserAccountExtension() {
            @Override
            public Collection<String> userSources() {
                return Arrays.asList("sso-a", "sso-b");
            }
        });
        assertEquals("sso-a", normalize(support, "SSO-A"));
        assertEquals("sso-b", normalize(support, "sso-b"));
    }

    @Test
    void unknownSourceIsRejected() {
        UserControllerTestSupport support = new UserControllerTestSupport();
        support.extensions.add(new UserAccountExtension() {
        });
        assertThrows(BusinessException.class, () -> normalize(support, "sso-a"));
    }
}
