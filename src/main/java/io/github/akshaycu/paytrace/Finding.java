package io.github.akshaycu.paytrace;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/** What the model proposes. It is not trusted until {@link #explains} agrees. */
public record Finding(
        Cause cause,
        @JsonPropertyDescription("Two or three plain sentences for the merchant's support team") String explanation,
        @JsonPropertyDescription("eventId of every ledger entry that supports the cause") List<String> evidence) {

    public enum Cause { NO_PAYOUT_FOUND, PAID_ON_ANOTHER_DAY, DUPLICATE_PAYOUT, ENTRY_LEFT_OUT, UNKNOWN }

    /**
     * Checks the proposed cause against the ledger. {@code cited} holds the entries named as evidence and
     * {@code window} every entry near that day. */
    boolean explains(DailyReport day, List<LedgerEntry> cited, List<LedgerEntry> window) {
        long difference = day.getDifferenceCents();
        LocalDate date = day.businessDate();
        return switch (cause) {
            case NO_PAYOUT_FOUND -> day.paidOutCents() == 0 && difference < 0
                    && window.stream().noneMatch(e -> e.type() == PaymentEvent.Type.PAYOUT && e.amountCents() == -difference);
            case PAID_ON_ANOTHER_DAY -> cited.stream().anyMatch(e ->
                    e.type() == PaymentEvent.Type.PAYOUT && !e.businessDate().equals(date) && e.amountCents() == -difference);
            case DUPLICATE_PAYOUT -> cited.stream().filter(e ->
                    e.type() == PaymentEvent.Type.PAYOUT && e.businessDate().equals(date) && e.amountCents() == difference).count() >= 2;
            case ENTRY_LEFT_OUT -> cited.stream().filter(e -> e.businessDate().equals(date))
                    .map(Finding::differenceIfLeftOut).filter(Objects::nonNull).anyMatch(d -> d == difference);
            case UNKNOWN -> false;
        };
    }

    /** The difference we would see if the payout had been calculated without this entry. */
    private static Long differenceIfLeftOut(LedgerEntry e) {
        return switch (e.type()) {
            case PAYMENT -> e.feeCents() - e.amountCents();
            case REFUND -> e.amountCents();
            case PAYOUT -> null;
        };
    }
}
