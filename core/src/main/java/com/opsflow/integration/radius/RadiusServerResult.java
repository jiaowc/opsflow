package com.opsflow.integration.radius;

/** 一台 RADIUS 服务器对一次 Access-Request 的结果（测试连接逐台显示）。不含密码、共享密钥 */
public class RadiusServerResult {

    public enum Outcome {
        ACCEPT,
        REJECT,
        CHALLENGE,
        /** 超时没有收到合法的响应 */
        TIMEOUT,
        /** 收到了响应，但认证码 / Message-Authenticator 校验不通过 */
        INVALID_RESPONSE,
        /** 地址解析失败、网络错误等 */
        ERROR
    }

    private final String server;
    private final Outcome outcome;
    private final String message;
    private final long elapsedMs;

    public RadiusServerResult(String server, Outcome outcome, String message, long elapsedMs) {
        this.server = server;
        this.outcome = outcome;
        this.message = message;
        this.elapsedMs = elapsedMs;
    }

    public String getServer() {
        return server;
    }

    public Outcome getOutcome() {
        return outcome;
    }

    public String getMessage() {
        return message;
    }

    public long getElapsedMs() {
        return elapsedMs;
    }

    /** 能确定账号密码对不对（通过、拒绝、挑战）；其余是服务器问题，可以换下一台 */
    public boolean isDefinitive() {
        return outcome == Outcome.ACCEPT || outcome == Outcome.REJECT || outcome == Outcome.CHALLENGE;
    }

    @Override
    public String toString() {
        return server + " " + outcome + " " + message + " (" + elapsedMs + "ms)";
    }
}
