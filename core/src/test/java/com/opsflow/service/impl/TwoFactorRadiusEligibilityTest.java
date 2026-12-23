package com.opsflow.service.impl;

import com.opsflow.dao.model.User;
import com.opsflow.service.TwoFactorService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** radius 来源的账号和 LDAP 一样适用平台两步验证；「RADIUS 已做多因素」开关打开后跳过（默认关） */
class TwoFactorRadiusEligibilityTest {

    private final TwoFactorTestSupport t = new TwoFactorTestSupport();

    private static User user(String source) {
        User u = new User();
        u.setId(1L);
        u.setSource(source);
        return u;
    }

    private void skipSwitch(String value) {
        when(t.config.get(anyString(), anyString())).thenAnswer(inv -> {
            if (TwoFactorService.CONFIG_TYPE.equals(inv.getArgument(0)) && TwoFactorService.POLICY_KEY.equals(inv.getArgument(1))) {
                return TwoFactorService.Policy.REQUIRED.code();
            }
            return "radius".equals(inv.getArgument(0)) && "skipPlatformTwoFactor".equals(inv.getArgument(1)) ? value : null;
        });
    }

    @Test
    void radiusAccountsAreEligibleByDefault() {
        skipSwitch(null);
        assertTrue(t.service.isEligible(user("radius")));
        assertTrue(t.service.isEligible(user("RADIUS")));
        assertTrue(t.service.isEligible(user("ldap")));
    }

    @Test
    void skipSwitchOnlyAffectsRadiusAccounts() {
        skipSwitch("true");
        assertFalse(t.service.isEligible(user("radius")));
        assertTrue(t.service.isEligible(user("local")));
        assertTrue(t.service.isEligible(user("ldap")));
    }
}
