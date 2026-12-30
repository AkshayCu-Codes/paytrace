package io.github.akshaycu.paytrace;

import io.github.akshaycu.paytrace.ImportFile.Source;
import io.github.akshaycu.paytrace.PaymentEvent.Type;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/** What the web page uses: upload files, see what matches, and ask about it. */
@RestController
@RequestMapping("/api/merchants/{merchantId}")
class ShopController {

    record Example(LocalDate date, Type type, long amountCents, long feeCents, String currency) {}

    record Preview(List<String> columns, ColumnMapping mapping, ColumnFinder.FoundBy foundBy, String provider,
                   List<Example> examples, int ready, int ignored, int problemCount, List<RowReader.Problem> problems) {}

    record Imported(int added, int alreadyThere, int ignored, int problemCount, List<RowReader.Problem> problems, boolean finished) {}

    record Question(@NotBlank @Size(max = 500) String question) {}

    private static final List<String> PROVIDERS = List.of("Stripe", "SumUp", "Square", "Zettle", "Worldpay", "Elavon", "Clover", "PayPal", "myPOS", "Dojo");
    private static final int SHOWN = 5;

    private final LedgerRepository ledger;
    private final EventPublisher events;
    private final ColumnFinder columns;
    private final PayoutInvestigator investigator;
    private final Assistant assistant;

    ShopController(LedgerRepository ledger, EventPublisher events, ColumnFinder columns, PayoutInvestigator investigator, Assistant assistant) {
        this.ledger = ledger;
        this.events = events;
        this.columns = columns;
        this.investigator = investigator;
        this.assistant = assistant;
    }

    @GetMapping("/overview")
    Overview overview(@PathVariable String merchantId) {
        return Overview.of(ledger.reconcile(merchantId));
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteEverything(@PathVariable String merchantId) {
        ledger.deleteAll(merchantId);
    }

    /** Shows how a file would be read. Saves nothing. */
    @PostMapping("/imports/preview")
    Preview preview(@PathVariable String merchantId, @RequestPart MultipartFile file, @RequestParam Source source,
                    @RequestPart(required = false) ColumnMapping mapping, @RequestParam(defaultValue = "") String provider) throws IOException {
        ImportFile table = ImportFile.read(file.getBytes());
        var found = mapping == null ? columns.find(table, source) : new ColumnFinder.Result(mapping, ColumnFinder.FoundBy.RULES);
        ColumnMapping m = found.mapping();
        if (mapping == null && m.date() != null) m = m.withDateOrder(RowReader.dateOrder(table, m.date()));
        String payer = provider.isBlank() && source == Source.BANK ? knownProvider(table, m.description()) : provider;
        if (!m.isUsableFor(source) || (source == Source.BANK && payer.isBlank())) {
            return new Preview(table.columns(), m, found.by(), payer, List.of(), 0, 0, 0, List.of());
        }
        var read = RowReader.read(table, source, m, merchantId, payer);
        var examples = read.events().stream().limit(SHOWN)
                .map(e -> new Example(e.businessDate(), e.type(), e.amountCents(), e.feeCents(), e.currency())).toList();
        return new Preview(table.columns(), m, found.by(), payer, examples, read.events().size(), read.ignored(), read.problems().size(),
                read.problems().stream().limit(SHOWN).toList());
    }

    @PostMapping("/imports")
    Imported importFile(@PathVariable String merchantId, @RequestPart MultipartFile file, @RequestParam Source source,
                        @RequestPart ColumnMapping mapping, @RequestParam(defaultValue = "") String provider) throws IOException, InterruptedException {
        if (!mapping.isUsableFor(source) || (source == Source.BANK && provider.isBlank())) {
            throw new IllegalArgumentException("Choose the columns first.");
        }
        var read = RowReader.read(ImportFile.read(file.getBytes()), source, mapping, merchantId, provider);
        var unique = read.events().stream().distinct().toList();
        var recorded = ledger.recorded(unique.stream().map(PaymentEvent::eventId).toList());
        // Rows from an earlier upload are not sent again. They could otherwise bring back data the owner is deleting.
        var added = unique.stream().filter(e -> !recorded.contains(e.eventId())).toList();
        var ids = added.stream().map(PaymentEvent::eventId).toList();
        events.publish(added);

        // The events travel through Kafka, so wait until they reach the ledger before the page reloads.
        boolean finished = false;
        for (int i = 0; i < 100 && !finished; i++) {
            finished = ledger.recorded(ids).size() == ids.size();
            if (!finished) Thread.sleep(100);
        }
        return new Imported(ids.size(), recorded.size(), read.ignored(), read.problems().size(), read.problems().stream().limit(SHOWN).toList(), finished);
    }

    /** POST, because an investigation can be a paid model call. */
    @PostMapping("/investigations")
    Overview.Row investigate(@PathVariable String merchantId, @RequestParam LocalDate date, @RequestParam String currency) {
        Reconciler.Result all = ledger.reconcile(merchantId).get(currency);
        Settlement settlement = (all == null ? Stream.<Settlement>empty() : all.settlements().stream())
                .filter(s -> s.covers(date, currency)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No sales on that day"));
        return Overview.row(settlement, investigator.investigate(settlement, all));
    }

    @PostMapping("/questions")
    Assistant.Reply ask(@PathVariable String merchantId, @Valid @RequestBody Question question) {
        return assistant.answer(question.question(), overview(merchantId));
    }

    @ExceptionHandler
    ProblemDetail badFile(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail noClaude(ClaudeAgent.UnavailableException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "The AI helper is not available right now. Everything else still works.");
    }

    private static String knownProvider(ImportFile table, String description) {
        if (description == null) return "";
        return PROVIDERS.stream().filter(name -> table.rows().stream()
                .anyMatch(r -> r.get(description).toLowerCase(Locale.ENGLISH).contains(name.toLowerCase(Locale.ENGLISH)))).findFirst().orElse("");
    }
}
