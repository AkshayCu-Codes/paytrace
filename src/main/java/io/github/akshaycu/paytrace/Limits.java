package io.github.akshaycu.paytrace;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Counts uses in the database, so a restart does not reset them. */
@Component
class Limits {

    private final JdbcClient jdbc;

    Limits(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Counts one use. Returns false once there have been more than {@code max} in the current window. */
    boolean allow(String key, int max, Duration window) {
        long length = window.toSeconds();
        Instant end = Instant.ofEpochSecond((Instant.now().getEpochSecond() / length + 1) * length);
        int used = jdbc.sql("""
                INSERT INTO usage_limit (key, expires_at, used) VALUES (?, ?, 1)
                ON CONFLICT (key, expires_at) DO UPDATE SET used = usage_limit.used + 1
                RETURNING used
                """).params(key, end.atOffset(ZoneOffset.UTC)).query(Integer.class).single();
        return used <= max;
    }

    @Scheduled(fixedDelayString = "PT1H")
    void deleteExpired() {
        jdbc.sql("DELETE FROM usage_limit WHERE expires_at < now()").update();
    }
}
