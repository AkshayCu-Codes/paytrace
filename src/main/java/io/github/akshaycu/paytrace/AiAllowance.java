package io.github.akshaycu.paytrace;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** AI requests cost money, so each shop and the whole site have a daily limit. */
@Component
class AiAllowance {

    private static final Duration DAY = Duration.ofDays(1);
    private static final int DEMO = 5;

    private final Limits limits;
    private final boolean enabled;
    private final int perShop;
    private final int total;

    AiAllowance(Limits limits, @Value("${paytrace.ai.enabled}") boolean enabled, @Value("${paytrace.ai.daily-per-shop}") int perShop,
                @Value("${paytrace.ai.daily-total}") int total) {
        this.limits = limits;
        this.enabled = enabled;
        this.perShop = perShop;
        this.total = total;
    }

    boolean enabled() {
        return enabled;
    }

    /** Counts one task for the shop that is signed in. */
    boolean take() {
        var shop = SecurityContextHolder.getContext().getAuthentication();
        boolean demo = shop.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_DEMO"));
        return limits.allow("ai:" + shop.getName(), demo ? DEMO : perShop, DAY) && limits.allow("ai", total, DAY);
    }
}
