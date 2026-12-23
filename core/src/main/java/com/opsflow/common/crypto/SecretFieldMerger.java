package com.opsflow.common.crypto;

import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

/**
 * 密钥类配置字段（LDAP 绑定密码、OIDC Client Secret 等）的公共读写规则：
 * <ul>
 *   <li>读接口只给掩码 {@link #MASK}（已设置）或空串（未设置），不回显明文；</li>
 *   <li>提交为空、为掩码或没带这个字段时沿用已保存的值，勾选「清除」时清空；</li>
 *   <li>存库前用 {@link SecretCipher} 加密，读出时解密；解不开（主密钥变了或密文损坏）当作未设置，只打警告。</li>
 * </ul>
 */
@Slf4j
public final class SecretFieldMerger {

    /** 前端回显用的占位，提交回来时视为「不修改」 */
    public static final String MASK = "******";

    private SecretFieldMerger() {
    }

    /** 给前端的值：已设置时为掩码，没设置时为空串 */
    public static String mask(String plain) {
        return StringUtils.hasText(plain) ? MASK : "";
    }

    /**
     * 合并提交的值和已保存的值。
     *
     * @param submitted 表单里的值，可为 null（没带这个字段）
     * @param current   已保存的明文
     * @param clear     是否勾选了清除
     */
    public static String merge(Object submitted, String current, boolean clear) {
        if (clear) {
            return null;
        }
        if (submitted == null) {
            return current;
        }
        String s = String.valueOf(submitted);
        return s.isEmpty() || MASK.equals(s) ? current : s;
    }

    /** 存库的值：有值时加密，空值存空串 */
    public static String encryptOrEmpty(String plain) {
        return StringUtils.hasText(plain) ? SecretCipher.encrypt(plain) : "";
    }

    /**
     * 解密存库的值；空值或解不开时返回 null。
     *
     * @param what 日志里的字段名，如「LDAP 绑定密码」
     */
    public static String decryptQuietly(String stored, String what) {
        if (!StringUtils.hasText(stored)) {
            return null;
        }
        try {
            return SecretCipher.decrypt(stored);
        } catch (RuntimeException e) {
            log.warn("{}无法解密，请重新填写: {}", what, e.getClass().getSimpleName());
            return null;
        }
    }
}
