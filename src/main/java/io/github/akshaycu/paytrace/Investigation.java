package io.github.akshaycu.paytrace;

import java.util.List;

public record Investigation(Status status, Finding.Cause cause, String explanation, List<LedgerEntry> evidence) {

    public enum Status { BALANCED, CONFIRMED, NEEDS_REVIEW, NOT_DUE_YET }

    static Investigation balanced() {
        return new Investigation(Status.BALANCED, null, "The money you received matches your sales.", List.of());
    }

    static Investigation notDueYet() {
        return new Investigation(Status.NOT_DUE_YET, null, "This money may still be on its way. Add a newer bank statement to check it.", List.of());
    }

    static Investigation needsReview() {
        return new Investigation(Status.NEEDS_REVIEW, null, "No single cause accounts for this difference. Ask your provider for a breakdown of the payout.", List.of());
    }
}
