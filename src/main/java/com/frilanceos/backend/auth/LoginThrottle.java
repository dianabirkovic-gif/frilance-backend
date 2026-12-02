package com.frilanceos.backend.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * In-memory brute-force brake for the credential endpoints (login and invite
 * claim): after {@link #MAX_FAILURES} failures for one email inside
 * {@link #WINDOW}, further attempts for that email are refused until the
 * window passes. Keyed by email rather than client IP because behind the
 * reverse proxy every caller shares the proxy's address.
 *
 * <p>Per-instance state: with several backend replicas the effective limit is
 * multiplied, which is still a large slowdown. A successful login clears the
 * counter. Trade-off: someone can lock a known email out for the window.
 */
@Component
public class LoginThrottle {

    static final int MAX_FAILURES = 10;
    static final Duration WINDOW = Duration.ofMinutes(15);
    private static final int MAX_TRACKED = 10_000;

    private record Attempts(int failures, Instant windowStart) {
    }

    private final ConcurrentHashMap<String, Attempts> byEmail = new ConcurrentHashMap<>();

    public boolean isBlocked(String email) {
        Attempts attempts = byEmail.get(key(email));
        if (attempts == null) {
            return false;
        }
        if (attempts.windowStart().plus(WINDOW).isBefore(Instant.now())) {
            byEmail.remove(key(email), attempts);
            return false;
        }
        return attempts.failures() >= MAX_FAILURES;
    }

    public void recordFailure(String email) {
        if (byEmail.size() > MAX_TRACKED) {
            Instant cutoff = Instant.now().minus(WINDOW);
            byEmail.values().removeIf(a -> a.windowStart().isBefore(cutoff));
            if (byEmail.size() > MAX_TRACKED) {
                return; // refuse to grow without bound under a flood of distinct emails
            }
        }
        Instant now = Instant.now();
        byEmail.merge(key(email), new Attempts(1, now), (old, ignored) ->
                old.windowStart().plus(WINDOW).isBefore(now)
                        ? new Attempts(1, now)
                        : new Attempts(old.failures() + 1, old.windowStart()));
    }

    public void recordSuccess(String email) {
        byEmail.remove(key(email));
    }

    private static String key(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
