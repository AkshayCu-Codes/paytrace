package io.github.akshaycu.paytrace;

import io.github.akshaycu.paytrace.Finding.Cause;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Finds simple causes without a model, and writes every explanation and message, so no wording comes from a model. */
final class Diagnosis {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private Diagnosis() {}

    static Investigation diagnose(Settlement s, List<LedgerEntry> unexplainedDeposits) {
        switch (s.status()) {
            case MATCHED: return Investigation.balanced();
            case PENDING: return Investigation.notDueYet();
            default:
        }
        long difference = s.total().getDifferenceCents();
        if (s.status() == Settlement.Status.MISSING) {
            return unexplainedDeposits.stream().filter(e -> e.amountCents() == -difference).findFirst()
                    .map(e -> confirmed(Cause.PAID_ON_ANOTHER_DAY, s, List.of(e)))
                    .orElseGet(() -> confirmed(Cause.NO_PAYOUT_FOUND, s, List.of()));
        }
        if (s.deposits().size() > 1) {
            if (s.deposits().stream().filter(e -> e.amountCents() == difference).count() >= 2) {
                return confirmed(Cause.DUPLICATE_PAYOUT, s, s.deposits());
            }
            return Investigation.needsReview();
        }
        var leftOut = s.sales().stream().filter(e -> e.netCents() == -difference).toList();
        if (!leftOut.isEmpty()) return confirmed(Cause.ENTRY_LEFT_OUT, s, leftOut);
        var refundedTwice = s.sales().stream()
                .filter(e -> e.type() == PaymentEvent.Type.REFUND && e.amountCents() == -difference).toList();
        if (!refundedTwice.isEmpty()) return confirmed(Cause.REFUND_TAKEN_TWICE, s, refundedTwice);
        var chargedBackTwice = s.sales().stream()
                .filter(e -> e.type() == PaymentEvent.Type.CHARGEBACK && e.netCents() == difference).toList();
        if (!chargedBackTwice.isEmpty()) return confirmed(Cause.CHARGEBACK_TAKEN_TWICE, s, chargedBackTwice);
        if (Finding.explains(Cause.FEES_TAKEN_TWICE, s.total(), List.of(), List.of())) return confirmed(Cause.FEES_TAKEN_TWICE, s, List.of());
        return Investigation.needsReview();
    }

    static Investigation confirmed(Cause cause, Settlement s, List<LedgerEntry> evidence) {
        return new Investigation(Investigation.Status.CONFIRMED, cause, explain(cause, s, evidence), evidence);
    }

    private static String explain(Cause cause, Settlement s, List<LedgerEntry> evidence) {
        String currency = s.total().currency();
        long difference = s.total().getDifferenceCents();
        String amount = Money.format(Math.abs(difference), currency);
        return switch (cause) {
            case NO_PAYOUT_FOUND -> "No deposit of " + amount + " appears in the bank statement within "
                    + Reconciler.MAX_DELAY_DAYS + " days of these sales.";
            case PAID_ON_ANOTHER_DAY -> "The full " + amount + " arrived late, on " + DATE.format(evidence.getFirst().businessDate()) + ".";
            case DUPLICATE_PAYOUT -> "The same deposit of " + amount + " arrived twice. Your provider may take one back.";
            case ENTRY_LEFT_OUT -> {
                // Several entries can each fit on their own. Then we know the amount, but not which one it was.
                boolean eachFits = evidence.size() > 1 && evidence.stream().allMatch(e -> e.netCents() == -difference);
                if (eachFits) yield evidence.size() + " transactions of the same value each account for the exact difference. One of them was probably left out.";
                yield "The payout is what you would get if " + (evidence.size() == 1 ? "this transaction was" : "these " + evidence.size() + " transactions were")
                        + " left out. " + (evidence.size() == 1 ? "It accounts" : "Together they account") + " for the exact difference.";
            }
            case REFUND_TAKEN_TWICE -> "The difference equals a refund of " + amount + ". It looks as if it was taken from you twice.";
            case CHARGEBACK_TAKEN_TWICE -> "The difference equals a chargeback of " + amount
                    + (evidence.getFirst().feeCents() > 0 ? ", including its fee" : "") + ". It looks as if it was taken from you twice.";
            case FEES_TAKEN_TWICE -> "The difference equals the fees for this payout. They look to have been charged twice.";
            case UNKNOWN -> "";
        };
    }

    /** A message the shop can send to its provider. */
    static String message(Settlement s, Investigation result) {
        DailyReport t = s.total();
        long difference = t.getDifferenceCents();
        String evidence = result.evidence().stream().map(e -> "- " + describe(e, t.currency())).collect(Collectors.joining("\n"));
        return Stream.of(
                "Hello,",
                "The payout for our sales on " + dates(s) + " does not match our records.",
                "Payout due: " + Money.format(t.getExpectedPayoutCents(), t.currency())
                        + "\nPayout received: " + Money.format(t.paidOutCents(), t.currency())
                        + "\nDifference: " + Money.format(Math.abs(difference), t.currency()) + (difference < 0 ? " too little" : " too much"),
                result.status() == Investigation.Status.CONFIRMED ? forProvider(result.cause()) : "We could not find the cause in our records.",
                evidence.isEmpty() ? "" : "Transactions:\n" + evidence,
                "Could you please send us a breakdown of this payout and tell us how it will be corrected?",
                "Kind regards")
                .filter(part -> !part.isEmpty()).collect(Collectors.joining("\n\n"));
    }

    private static String forProvider(Cause cause) {
        return switch (cause) {
            case NO_PAYOUT_FOUND -> "We cannot find this payout in our bank statement.";
            case PAID_ON_ANOTHER_DAY -> "The money arrived much later than expected.";
            case DUPLICATE_PAYOUT -> "The same payout seems to have been sent twice.";
            case ENTRY_LEFT_OUT -> "The difference suggests that a transaction was left out of the payout.";
            case REFUND_TAKEN_TWICE -> "The difference suggests that a refund was deducted twice.";
            case CHARGEBACK_TAKEN_TWICE -> "The difference suggests that a chargeback was deducted twice.";
            case FEES_TAKEN_TWICE -> "The difference suggests that the fees were deducted twice.";
            case UNKNOWN -> "";
        };
    }

    private static String describe(LedgerEntry e, String currency) {
        String kind = e.type().name().charAt(0) + e.type().name().substring(1).toLowerCase(Locale.ENGLISH);
        return kind + " of " + Money.format(e.amountCents(), currency) + " on " + DATE.format(e.businessDate())
                + (e.type() == PaymentEvent.Type.CHARGEBACK && e.feeCents() > 0 ? ", with a fee of " + Money.format(e.feeCents(), currency) : "")
                + (e.reference() == null ? "" : ", reference " + e.reference());
    }

    static String dates(Settlement s) {
        LocalDate last = s.total().businessDate();
        return s.from().equals(last) ? DATE.format(last) : DATE.format(s.from()) + " to " + DATE.format(last);
    }
}
