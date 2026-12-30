package io.github.akshaycu.paytrace;

import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** For other systems: send single events and read plain daily totals. */
@RestController
@RequestMapping("/api")
public class PaymentController {

    private final EventPublisher events;
    private final LedgerRepository ledger;

    public PaymentController(EventPublisher events, LedgerRepository ledger) {
        this.events = events;
        this.ledger = ledger;
    }

    @PostMapping("/events")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void publish(@Valid @RequestBody PaymentEvent event) {
        events.publish(List.of(event));
    }

    @GetMapping("/merchants/{merchantId}/report")
    public List<DailyReport> report(@PathVariable String merchantId, @RequestParam LocalDate from, @RequestParam LocalDate to) {
        if (from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "'from' must not be after 'to'");
        }
        return ledger.dailyReport(merchantId, from, to);
    }
}
