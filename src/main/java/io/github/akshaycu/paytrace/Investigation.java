package io.github.akshaycu.paytrace;

import java.util.List;

public record Investigation(Status status, Finding.Cause cause, String explanation, List<LedgerEntry> evidence) {

    public enum Status { BALANCED, CONFIRMED, NEEDS_REVIEW }

    static Investigation balanced() {
        return new Investigation(Status.BALANCED, null, "The payout matches the ledger.", List.of());
    }

    static Investigation needsReview() {
        return new Investigation(Status.NEEDS_REVIEW, null, "No cause could be confirmed from the ledger. A person should check this day.", List.of());
    }
}
