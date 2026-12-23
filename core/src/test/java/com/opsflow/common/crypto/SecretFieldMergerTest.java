package com.opsflow.common.crypto;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 密钥类字段（LDAP 绑定密码、OIDC Client Secret 等）的公共读写规则：
 * 读接口只给掩码；提交为空或掩码表示不修改；勾选清除时清空；存库前加密、读出时解密，解不开当作未设置。
 */
class SecretFieldMergerTest {

    @BeforeEach
    void setUp() {
        TestSecretKey.use();
    }

    @AfterEach
    void tearDown() {
        TestSecretKey.clear();
    }

    @Test
    void 读接口已设置时给掩码_没设置给空串() {
        assertEquals(SecretFieldMerger.MASK, SecretFieldMerger.mask("s3cret"));
        assertEquals("", SecretFieldMerger.mask(null));
        assertEquals("", SecretFieldMerger.mask(" "));
    }

    @Test
    void 提交为空_掩码_或没带时沿用已保存的() {
        assertEquals("old", SecretFieldMerger.merge(null, "old", false));
        assertEquals("old", SecretFieldMerger.merge("", "old", false));
        assertEquals("old", SecretFieldMerger.merge(SecretFieldMerger.MASK, "old", false));
        assertEquals("new", SecretFieldMerger.merge("new", "old", false));
    }

    @Test
    void 勾选清除时清空() {
        assertNull(SecretFieldMerger.merge("new", "old", true));
        assertNull(SecretFieldMerger.merge(null, "old", true));
    }

    @Test
    void 存库加密_读出解密_空值存空串() {
        String stored = SecretFieldMerger.encryptOrEmpty("s3cret");
        assertTrue(SecretCipher.isEncrypted(stored), stored);
        assertEquals("s3cret", SecretFieldMerger.decryptQuietly(stored, "测试密钥"));
        assertEquals("", SecretFieldMerger.encryptOrEmpty(null));
        assertNull(SecretFieldMerger.decryptQuietly("", "测试密钥"));
        assertNull(SecretFieldMerger.decryptQuietly(null, "测试密钥"));
    }

    @Test
    void 密文损坏时当作未设置() {
        assertNull(SecretFieldMerger.decryptQuietly(SecretCipher.PREFIX + "broken!!", "测试密钥"));
    }
}
