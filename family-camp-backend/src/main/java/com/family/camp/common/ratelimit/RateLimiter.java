package com.family.camp.common.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;

/**
 * Simple in-memory fixed-window limiter for public endpoints (docs/10 §2, §5). Single application
 * instance only; replace with a shared store if the backend is ever scaled out. Keys should be hashed
 * or otherwise non-sensitive (no raw phone numbers kept longer than the window).
 */
@Component
public class RateLimiter {

    private record Window(long startMillis, int count) {
    }

    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;

    public RateLimiter(Clock clock) {
        this.clock = clock;
    }

    /** @return true if allowed (and counted), false if the limit for this window is exhausted */
    public boolean tryAcquire(String bucket, String key, int limit, Duration window) {
        long now = clock.millis();
        long size = window.toMillis();
        String id = bucket + '|' + key;
        Window updated = windows.compute(id, (k, w) -> {
            if (w == null || now - w.startMillis() >= size) {
                return new Window(now, 1);
            }
            return new Window(w.startMillis(), w.count() + 1);
        });
        return updated.count() <= limit;
    }

    public void acquireOrThrow(String bucket, String key, int limit, Duration window) {
        if (!tryAcquire(bucket, key, limit, window)) {
            throw new BusinessException(ErrorCode.RATE_LIMITED);
        }
    }

    /** Drops windows older than an hour so memory stays bounded. */
    @Scheduled(fixedDelay = 300_000)
    void evictOld() {
        long cutoff = clock.millis() - Duration.ofHours(1).toMillis();
        windows.values().removeIf(w -> w.startMillis() < cutoff);
    }

    /** Test support. */
    public void clear() {
        windows.clear();
    }
}
