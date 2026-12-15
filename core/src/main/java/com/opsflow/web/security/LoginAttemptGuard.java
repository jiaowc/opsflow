package com.opsflow.web.security;

import org.springframework.stereotype.Component;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Comparator;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 登录失败限流：同一用户名连续失败 MAX_FAILURES 次后锁定 LOCK_MILLIS。
 * 仅进程内计数，多实例部署时各实例独立计数。
 * <p>记录数达到 MAX_TRACKED 时，先清掉过期的锁定，再从最久没失败过的开始淘汰未锁定的记录；
 * 仍在锁定期内的记录永远不淘汰（全是锁定记录时允许超出上限，锁定到期后自然回收），
 * 否则用大量随机用户名刷满记录就能解开目标账号的锁定。</p>
 */
@Component
public class LoginAttemptGuard {

    private static final Logger log = LoggerFactory.getLogger(LoginAttemptGuard.class);

    private static final int MAX_FAILURES = 5;
    private static final long LOCK_MILLIS = 15 * 60 * 1000L;
    private static final int MAX_TRACKED = 10000;
    /** 淘汰到容量的这个比例为止，避免每次失败都触发一次淘汰 */
    private static final int EVICT_TO = MAX_TRACKED * 9 / 10;

    private final Map<String, Attempt> attempts = new ConcurrentHashMap<>();

    /** 超出上限的告警最多每分钟打一次 */
    private long lastOverflowWarnAt;

    /**
     * @return 剩余锁定秒数；未锁定返回 0
     */
    public long lockedSeconds(String username) {
        Attempt attempt = attempts.get(key(username));
        if (attempt == null || attempt.lockedUntil == 0) {
            return 0;
        }
        long remaining = attempt.lockedUntil - System.currentTimeMillis();
        if (remaining <= 0) {
            attempts.remove(key(username));
            return 0;
        }
        return (remaining + 999) / 1000;
    }

    public void recordFailure(String username) {
        if (attempts.size() >= MAX_TRACKED) {
            evict(System.currentTimeMillis());
        }
        attempts.compute(key(username), (k, attempt) -> {
            Attempt next = attempt != null ? attempt : new Attempt();
            long now = System.currentTimeMillis();
            next.failures++;
            next.lastFailureAt = now;
            if (next.failures >= MAX_FAILURES) {
                next.lockedUntil = now + LOCK_MILLIS;
            }
            return next;
        });
    }

    /** 清掉过期的锁定，再按最后一次失败时间从旧到新淘汰未锁定的记录；不动仍在锁定期内的记录 */
    private synchronized void evict(long now) {
        if (attempts.size() < MAX_TRACKED) {
            return;
        }
        attempts.values().removeIf(a -> a.lockedUntil != 0 && a.lockedUntil < now);
        int excess = attempts.size() - EVICT_TO;
        if (excess > 0) {
            attempts.entrySet().stream()
                    .filter(e -> e.getValue().lockedUntil == 0)
                    .sorted(Comparator.comparingLong(e -> e.getValue().lastFailureAt))
                    .limit(excess)
                    .map(Map.Entry::getKey)
                    .collect(Collectors.toList())
                    .forEach(attempts::remove);
        }
        if (attempts.size() >= MAX_TRACKED && now - lastOverflowWarnAt >= 60_000L) {
            lastOverflowWarnAt = now;
            log.warn("登录失败记录 {} 条，都在锁定期内，暂时超出上限 {}（锁定到期后自动回收）", attempts.size(), MAX_TRACKED);
        }
    }

    public void recordSuccess(String username) {
        attempts.remove(key(username));
    }

    private String key(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    private static final class Attempt {
        private int failures;
        private long lockedUntil;
        private long lastFailureAt;
    }
}
