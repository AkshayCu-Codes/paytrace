package io.github.akshaycu.paytrace;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.time.LocalDate;
import java.util.List;

/** What the model proposes. It is not trusted until {@link #explains} agrees. */
public record Finding(
        Cause cause,
        @JsonPropertyDescription("eventId of every ledger entry that supports the cause") List<String> evidence) {

    public enum Cause {
        NO_PAYOUT_FOUND, PAID_ON_ANOTHER_DAY, DUPLICATE_PAYOUT, ENTRY_LEFT_OUT, REFUND_TAKEN_TWICE, CHARGEBACK_TAKEN_TWICE,
        FEES_TAKEN_TWICE, UNKNOWN
    }

    boolean explains(DailyReport day, List<LedgerEntry> cited, List<LedgerEntry> window) {
        return explains(cause, day, cited, window);
    }

    /**
     * Checks a cause against the ledger. {@code cited} holds the entries named as evidence and
     * {@code window} every entry near that day.
     */
    static boolean explains(Cause cause, DailyReport day, List<LedgerEntry> cited, List<LedgerEntry> window) {
        long difference = day.getDifferenceCents();
        LocalDate date = day.businessDate();
        return switch (cause) {
            case NO_PAYOUT_FOUND -> day.paidOutCents() == 0 && difference < 0
                    && window.stream().noneMatch(e -> e.type() == PaymentEvent.Type.PAYOUT && e.amountCents() == -difference);
            case PAID_ON_ANOTHER_DAY -> cited.stream().anyMatch(e ->
                    e.type() == PaymentEvent.Type.PAYOUT && !e.businessDate().equals(date) && e.amountCents() == -difference);
            case DUPLICATE_PAYOUT -> cited.stream().filter(e ->
                    e.type() == PaymentEvent.Type.PAYOUT && e.businessDate().equals(date) && e.amountCents() == difference).count() >= 2;
            // Leaving an entry out changes the payout by the opposite of what the entry adds.
            case ENTRY_LEFT_OUT -> !cited.isEmpty()
                    && cited.stream().allMatch(e -> e.type() != PaymentEvent.Type.PAYOUT && e.businessDate().equals(date))
                    && cited.stream().mapToLong(LedgerEntry::netCents).sum() == -difference;
            case REFUND_TAKEN_TWICE -> cited.size() == 1 && cited.getFirst().type() == PaymentEvent.Type.REFUND
                    && cited.getFirst().businessDate().equals(date) && cited.getFirst().amountCents() == -difference;
            case CHARGEBACK_TAKEN_TWICE -> cited.size() == 1 && cited.getFirst().type() == PaymentEvent.Type.CHARGEBACK
                    && cited.getFirst().businessDate().equals(date) && cited.getFirst().netCents() == difference;
            case FEES_TAKEN_TWICE -> day.feesCents() > 0 && day.feesCents() == -difference;
            case UNKNOWN -> false;
        };
    }
}
