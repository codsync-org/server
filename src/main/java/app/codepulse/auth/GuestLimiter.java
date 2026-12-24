package app.codepulse.auth;

import app.codepulse.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Keeps one address from creating more than a handful of guest profiles an hour. In memory, per server. */
@Component
public class GuestLimiter {
    static final int MAX_PER_HOUR = 10;
    private final Map<String, Deque<Instant>> seen = new ConcurrentHashMap<>();

    public void check(String ip) {
        Instant cutoff = Instant.now().minusSeconds(3600);
        Deque<Instant> q = seen.computeIfAbsent(ip == null ? "?" : ip, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && q.peekFirst().isBefore(cutoff)) q.pollFirst();
            if (q.size() >= MAX_PER_HOUR) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "guest_limit", "Too many new guest profiles, try again later");
            }
            q.addLast(Instant.now());
        }
        if (seen.size() > 10_000) seen.entrySet().removeIf(e -> e.getValue().isEmpty());
    }
}
