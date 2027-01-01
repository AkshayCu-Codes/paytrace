package io.github.akshaycu.paytrace;

import com.anthropic.models.beta.messages.BetaToolUseBlock;
import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Finds out why a payout is wrong when the simple checks in {@link Diagnosis} cannot. Claude chooses what to look up
 * and proposes a cause, then {@link Finding#explains} checks that cause against the ledger.
 */
@Service
public class PayoutInvestigator {

    private static final Logger log = LoggerFactory.getLogger(PayoutInvestigator.class);
    private static final int WINDOW_DAYS = 30;

    private static final String INSTRUCTIONS = """
            You investigate why a shop's payout does not match its sales. The payout may cover several days of sales, \
            which are shown to you as one day.
            Payout due = payments - refunds - chargebacks - fees. Difference = paid out - payout due. Amounts are in cents.
            Simple causes with one transaction were already ruled out, so look for combinations.
            Use the tools to look at the entries, then choose the cause that explains the exact difference:
            - ENTRY_LEFT_OUT: the payout was calculated without one or more payments, refunds or chargebacks from the day. Leaving out \
            a payment changes the payout by -(amount - fee), and leaving out a refund changes it by +amount, \
            and leaving out a chargeback changes it by +(amount + fee). Cite all of them.
            - PAID_ON_ANOTHER_DAY: a payout for the missing amount is dated on a different day.
            - DUPLICATE_PAYOUT: the same payout was made twice.
            - NO_PAYOUT_FOUND: nothing was paid out, and no matching payout exists on another day.
            - UNKNOWN: none of these explains the exact difference.
            Cite only event IDs that a tool returned. Choose UNKNOWN rather than guess.
            """;

    // The tools take no merchant ID, so the model cannot ask for another merchant's data.
    @JsonClassDescription("Lists every payment, refund, chargeback and payout for this merchant on one date.")
    static class ListEntries {
        @JsonPropertyDescription("Date as YYYY-MM-DD, within 30 days of the day being investigated")
        public String date;
    }

    @JsonClassDescription("Finds this merchant's payouts of an exact amount, within 30 days of the day being investigated.")
    static class FindPayouts {
        @JsonPropertyDescription("Amount in cents, greater than zero")
        public long amountCents;
    }

    /** What the model sees. References stay out, because a provider's file can put names in them. */
    record Seen(String eventId, PaymentEvent.Type type, long amountCents, long feeCents, LocalDate date) {
        static Seen of(LedgerEntry e) {
            return new Seen(e.eventId().toString(), e.type(), e.amountCents(), e.feeCents(), e.businessDate());
        }
    }

    private final ClaudeAgent claude;
    private final MeterRegistry metrics;

    public PayoutInvestigator(ClaudeAgent claude, MeterRegistry metrics) {
        this.claude = claude;
        this.metrics = metrics;
    }

    Investigation investigate(Settlement settlement, Reconciler.Result all) {
        Investigation simple = Diagnosis.diagnose(settlement, all.unexplainedDeposits());
        if (simple.status() != Investigation.Status.NEEDS_REVIEW) return simple;

        DailyReport day = settlement.total();
        // Deposits that paid for other days are left out, so they cannot be used as an explanation here.
        var others = Stream.concat(
                all.settlements().stream().filter(s -> s != settlement).flatMap(s -> s.sales().stream()),
                all.unexplainedDeposits().stream());
        List<LedgerEntry> window = Stream.concat(settlement.asOneDay().stream(), others)
                .filter(e -> !e.businessDate().isBefore(settlement.from().minusDays(WINDOW_DAYS))
                        && !e.businessDate().isAfter(day.businessDate().plusDays(WINDOW_DAYS)))
                .toList();

        Finding finding = claude.run(Finding.class, INSTRUCTIONS, List.of(ListEntries.class, FindPayouts.class),
                "Investigate this day:\n" + claude.write(day), call -> runTool(call, window));
        Investigation result = check(finding, settlement, window);

        metrics.counter("paytrace.investigations", "status", result.status().name()).increment();
        log.info("Investigated {} {}: proposed {}, {}", day.businessDate(), day.currency(),
                finding == null ? "nothing" : finding.cause(), result.status());
        return result;
    }

    private static Investigation check(Finding finding, Settlement settlement, List<LedgerEntry> window) {
        if (finding == null) return Investigation.needsReview();
        var cited = window.stream().filter(e -> finding.evidence().contains(e.eventId().toString())).toList();
        boolean allReal = cited.size() == finding.evidence().stream().distinct().count();
        if (!allReal || !finding.explains(settlement.total(), cited, window)) return Investigation.needsReview();
        // Show the entries with their own dates again.
        var originals = Stream.concat(settlement.sales().stream(), settlement.deposits().stream()).toList();
        var evidence = cited.stream()
                .map(e -> originals.stream().filter(o -> o.eventId().equals(e.eventId())).findFirst().orElse(e)).toList();
        return Diagnosis.confirmed(finding.cause(), settlement, evidence);
    }

    private static List<Seen> runTool(BetaToolUseBlock call, List<LedgerEntry> window) {
        return switch (call.name()) {
            case "list_entries" -> {
                LocalDate date = LocalDate.parse(call.input(ListEntries.class).date);
                yield window.stream().filter(e -> e.businessDate().equals(date)).map(Seen::of).toList();
            }
            case "find_payouts" -> {
                long amount = call.input(FindPayouts.class).amountCents;
                yield window.stream().filter(e -> e.type() == PaymentEvent.Type.PAYOUT && e.amountCents() == amount).map(Seen::of).toList();
            }
            default -> throw new IllegalArgumentException("Unknown tool");
        };
    }
}
