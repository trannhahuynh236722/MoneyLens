package com.moneylens.backend.buddy;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class BuddyQuota {
    private final Clock clock;
    private final int perUser;
    private final int total;
    private final Map<String, Integer> counts = new HashMap<>();
    private long minute = Long.MIN_VALUE;
    private int used;

    public BuddyQuota(Clock clock,
            @Value("${moneylens.buddy.requests-per-user-minute:5}") int perUser,
            @Value("${moneylens.buddy.requests-per-minute:5}") int total) {
        this.clock = clock;
        this.perUser = Math.max(1, perUser);
        this.total = Math.max(1, Math.min(5, total));
    }

    public synchronized boolean acquire(String subject) {
        long current = clock.instant().getEpochSecond() / 60;
        if (current != minute) {
            minute = current;
            used = 0;
            counts.clear();
        }
        int count = counts.getOrDefault(subject, 0);
        if (used >= total || count >= perUser) return false;
        counts.put(subject, count + 1);
        used++;
        return true;
    }
}
