package io.github.akshaycu.paytrace;

import java.time.LocalDate;

public record DailyReport(
        LocalDate businessDate,
        String currency,
        long paymentsCents,
        long refundsCents,
        long chargebacksCents,
        long feesCents,
        long paidOutCents) {

    public enum Status { BALANCED, UNDERPAID, OVERPAID }

    /** What the merchant should receive for the day. */
    public long getExpectedPayoutCents() {
        return paymentsCents - refundsCents - chargebacksCents - feesCents;
    }

    public long getDifferenceCents() {
        return paidOutCents - getExpectedPayoutCents();
    }

    public Status getStatus() {
        long difference = getDifferenceCents();
        if (difference == 0) return Status.BALANCED;
        return difference < 0 ? Status.UNDERPAID : Status.OVERPAID;
    }
}
