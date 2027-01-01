package io.github.akshaycu.paytrace;

import java.time.LocalDate;
import java.util.UUID;

public record LedgerEntry(UUID eventId, PaymentEvent.Type type, long amountCents, long feeCents,
                          LocalDate businessDate, String reference) {

    /** What this entry adds to the payout due. Deposits add nothing. */
    long netCents() {
        return switch (type) {
            case PAYMENT -> amountCents - feeCents;
            case REFUND -> -amountCents;
            case CHARGEBACK -> -amountCents - feeCents;
            case PAYOUT -> 0;
        };
    }

    LedgerEntry on(LocalDate date) {
        return new LedgerEntry(eventId, type, amountCents, feeCents, date, reference);
    }
}
