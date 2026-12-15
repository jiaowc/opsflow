package com.opsflow.common.crypto;

import java.util.Arrays;

/** 测试里给 {@link SecretCipher} 换一个固定的主密钥（其他包的测试也能用），用完调 {@link #clear()} 还原 */
public final class TestSecretKey {

    private TestSecretKey() {
    }

    public static void use() {
        byte[] key = new byte[32];
        Arrays.fill(key, (byte) 7);
        SecretCipher.useKeyForTest(key);
    }

    public static void clear() {
        SecretCipher.useKeyForTest(null);
    }
}
