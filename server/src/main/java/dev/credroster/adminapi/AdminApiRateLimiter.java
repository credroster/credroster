package dev.credroster.adminapi;

import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A simple per-key fixed-window rate limit for the admin API, since it is an automation entry point. In-memory and
 * per-instance: it caps bursts from one key, not a coordinated limit across several server instances. A limit of 0 or
 * less turns it off. Configure with {@code credroster.admin-api.rate-limit-per-minute}.
 */
@Singleton
public class AdminApiRateLimiter {

    private final int perMinute;
    private final Clock clock;
    private final ConcurrentHashMap<UUID, Window> windows = new ConcurrentHashMap<>();

    public AdminApiRateLimiter(@Value("${credroster.admin-api.rate-limit-per-minute:300}") int perMinute, Clock clock) {
        this.perMinute = perMinute;
        this.clock = clock;
    }

    /** True if this key may make another call now; false once it has exceeded the limit for the current minute. */
    public boolean tryAcquire(UUID keyId) {
        if (perMinute <= 0) {
            return true;
        }
        long minute = clock.instant().getEpochSecond() / 60;
        Window updated = windows.compute(keyId, (id, current) ->
                current != null && current.minute() == minute ? current.increment() : new Window(minute, 1));
        return updated.count() <= perMinute;
    }

    private record Window(long minute, int count) {
        Window increment() {
            return new Window(minute, count + 1);
        }
    }
}
