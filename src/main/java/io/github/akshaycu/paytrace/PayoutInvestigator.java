package io.github.akshaycu.paytrace;

import com.anthropic.client.AnthropicClient;
import com.anthropic.errors.AnthropicInvalidDataException;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral;
import com.anthropic.models.beta.messages.BetaContentBlockParam;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaToolResultBlockParam;
import com.anthropic.models.beta.messages.BetaToolUseBlock;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Finds out why a payout is wrong. Claude chooses what to look up and proposes a cause,
 * then {@link Finding#explains} checks that cause against the ledger.
 */
@Service
public class PayoutInvestigator {

    private static final Logger log = LoggerFactory.getLogger(PayoutInvestigator.class);
    private static final int MAX_REQUESTS = 6;
    private static final int WINDOW_DAYS = 30;

    private static final String INSTRUCTIONS = """
            You investigate why a merchant's payout does not match the ledger for one day.
            Payout due = payments - refunds - fees. Difference = paid out - payout due. Amounts are in cents.
            Use the tools to look at the entries, then choose the cause that explains the exact difference:
            - NO_PAYOUT_FOUND: nothing was paid out for the day, and no matching payout exists on another day.
            - PAID_ON_ANOTHER_DAY: a payout for the missing amount is dated on a different day.
            - DUPLICATE_PAYOUT: the same payout was made twice on the day.
            - ENTRY_LEFT_OUT: the payout was calculated without one payment or refund from the day.
            - UNKNOWN: none of these explains the exact difference.
            Cite only event IDs that a tool returned. Choose UNKNOWN rather than guess.
            """;

    // The tools take no merchant ID, so the model cannot ask for another merchant's data.
    @JsonClassDescription("Lists every payment, refund and payout for this merchant on one date.")
    static class ListEntries {
        @JsonPropertyDescription("Date as YYYY-MM-DD, within 30 days of the day being investigated")
        public String date;
    }

    @JsonClassDescription("Finds this merchant's payouts of an exact amount, within 30 days of the day being investigated.")
    static class FindPayouts {
        @JsonPropertyDescription("Amount in cents, greater than zero")
        public long amountCents;
    }

    private final ObjectProvider<AnthropicClient> claude;
    private final LedgerRepository ledger;
    private final ObjectMapper json;
    private final MeterRegistry metrics;
    private final String model;

    public PayoutInvestigator(ObjectProvider<AnthropicClient> claude, LedgerRepository ledger, ObjectMapper json,
                              MeterRegistry metrics, @Value("${paytrace.model}") String model) {
        this.claude = claude;
        this.ledger = ledger;
        this.json = json;
        this.metrics = metrics;
        this.model = model;
    }

    public Investigation investigate(String merchantId, DailyReport day) {
        if (day.getStatus() == DailyReport.Status.BALANCED) return Investigation.balanced();

        List<LedgerEntry> window = ledger.entries(merchantId, day.currency(),
                day.businessDate().minusDays(WINDOW_DAYS), day.businessDate().plusDays(WINDOW_DAYS));
        Finding finding = askClaude(day, window);
        Investigation result = check(finding, day, window);

        metrics.counter("paytrace.investigations", "status", result.status().name()).increment();
        log.info("Investigated {} {}: proposed {}, {}", day.businessDate(), day.currency(),
                finding == null ? "nothing" : finding.cause(), result.status());
        return result;
    }

    private static Investigation check(Finding finding, DailyReport day, List<LedgerEntry> window) {
        if (finding == null) return Investigation.needsReview();
        var cited = window.stream().filter(e -> finding.evidence().contains(e.eventId().toString())).toList();
        boolean allReal = cited.size() == finding.evidence().stream().distinct().count();
        if (!allReal || !finding.explains(day, cited, window)) return Investigation.needsReview();
        return new Investigation(Investigation.Status.CONFIRMED, finding.cause(), finding.explanation(), cited);
    }

    /** Returns null if Claude gives no usable answer. */
    private Finding askClaude(DailyReport day, List<LedgerEntry> window) {
        var conversation = MessageCreateParams.builder()
                .model(model)
                .maxTokens(16_000)
                .system(INSTRUCTIONS)
                .cacheControl(BetaCacheControlEphemeral.builder().build())
                .addTool(ListEntries.class)
                .addTool(FindPayouts.class)
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .fallbacksDefault()
                .outputConfig(Finding.class, BetaOutputConfig.Effort.MEDIUM)
                .addUserMessage("Investigate this day:\n" + write(day));

        for (int request = 0; request < MAX_REQUESTS; request++) {
            var reply = claude.getObject().beta().messages().create(conversation.build());
            BetaStopReason stop = reply.stopReason().orElse(null);

            if (BetaStopReason.END_TURN.equals(stop)) {
                try {
                    return reply.content().stream().flatMap(block -> block.text().stream())
                            .reduce((earlier, last) -> last).map(text -> text.text()).orElse(null);
                } catch (AnthropicInvalidDataException e) {
                    log.warn("Claude's answer did not match the expected format");
                    return null;
                }
            }
            if (!BetaStopReason.TOOL_USE.equals(stop)) {
                log.warn("Claude stopped early: {}", stop);
                return null;
            }

            List<BetaContentBlockParam> results = new ArrayList<>();
            for (var block : reply.rawMessage().content()) {
                block.toolUse().ifPresent(call -> results.add(BetaContentBlockParam.ofToolResult(runTool(call, window))));
            }
            conversation.addMessage(reply.rawMessage()).addUserMessageOfContentBlockParams(results);
        }
        log.warn("Claude reached the limit of {} requests", MAX_REQUESTS);
        return null;
    }

    private BetaToolResultBlockParam runTool(BetaToolUseBlock call, List<LedgerEntry> window) {
        var result = BetaToolResultBlockParam.builder().toolUseId(call.id());
        try {
            List<LedgerEntry> found = switch (call.name()) {
                case "list_entries" -> {
                    LocalDate date = LocalDate.parse(call.input(ListEntries.class).date);
                    yield window.stream().filter(e -> e.businessDate().equals(date)).toList();
                }
                case "find_payouts" -> {
                    long amount = call.input(FindPayouts.class).amountCents;
                    yield window.stream().filter(e -> e.type() == PaymentEvent.Type.PAYOUT && e.amountCents() == amount).toList();
                }
                default -> throw new IllegalArgumentException("Unknown tool");
            };
            return result.content(write(found)).build();
        } catch (RuntimeException e) {
            // Tell Claude what went wrong, so it can correct the call.
            return result.content("Invalid call: " + e.getMessage()).isError(true).build();
        }
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
