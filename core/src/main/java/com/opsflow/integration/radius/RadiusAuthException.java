package com.opsflow.integration.radius;

/**
 * RADIUS 认证失败。消息不含密码和共享密钥，可以直接展示给管理员或写日志。
 */
public class RadiusAuthException extends Exception {

    public enum Reason {
        /** 服务器明确拒绝（Access-Reject），或用户名、密码本身不合法：计入登录失败次数 */
        BAD_CREDENTIALS,
        /** 服务器要求二次挑战（Access-Challenge）：第一版不支持 */
        CHALLENGE,
        /** 所有服务器都超时、连不上或响应校验不通过 */
        UNAVAILABLE,
        /** 配置不完整 */
        CONFIG
    }

    private final Reason reason;

    public RadiusAuthException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
