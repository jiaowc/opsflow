package com.opsflow.integration.credential;

import com.opsflow.dao.model.Component;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 认证类型为 none 的组件按无认证处理，即使库里还残留旧的 auth_config */
class ComponentAuthResolverNoneTest {

    @Test
    void noneIgnoresLeftoverAuthConfig() {
        ComponentAuthResolver resolver = MockInjector.inject(new ComponentAuthResolver());
        Component c = new Component();
        c.setAuthType("none");
        c.setAuthConfig("{\"username\":\"admin\",\"password\":\"old\"}");
        ResolvedAuth auth = resolver.resolve(c);
        assertFalse(auth.hasAuth());
        assertTrue(auth.getAuthConfig().isEmpty());
    }

    @Test
    void manualAuthStillResolved() {
        ComponentAuthResolver resolver = MockInjector.inject(new ComponentAuthResolver());
        Component c = new Component();
        c.setAuthType("username_password");
        c.setAuthConfig("{\"username\":\"admin\",\"password\":\"pw\"}");
        assertTrue(resolver.resolve(c).hasAuth());
    }
}
