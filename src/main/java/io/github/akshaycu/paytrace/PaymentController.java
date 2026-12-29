package io.github.akshaycu.paytrace;

import com.anthropic.errors.AnthropicException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
public class PaymentController {

    private static final Logger log = LoggerFactory.getLogger(PaymentController.class);

    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;
    private final LedgerRepository ledger;
    private final PayoutInvestigator investigator;
    private final String topic;

    public PaymentController(KafkaTemplate<String, String> kafka, ObjectMapper json, LedgerRepository ledger,
                             PayoutInvestigator investigator, @Value("${paytrace.topic}") String topic) {
        this.kafka = kafka;
        this.json = json;
        this.ledger = ledger;
        this.investigator = investigator;
        this.topic = topic;
    }

    /** Replies only after Kafka confirms the write, so an accepted event is not lost. */
    @PostMapping("/events")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void publish(@Valid @RequestBody PaymentEvent event) throws JsonProcessingException {
        String message = json.writeValueAsString(event);
        try {
            // Keyed by merchant, so one merchant's events stay in order.
            kafka.send(topic, event.merchantId(), message).get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Event not accepted", e);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Event not accepted", e);
        }
    }

    @GetMapping("/merchants/{merchantId}/report")
    public List<DailyReport> report(@PathVariable String merchantId, @RequestParam LocalDate from, @RequestParam LocalDate to) {
        if (from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "'from' must not be after 'to'");
        }
        return ledger.dailyReport(merchantId, from, to);
    }

    /** POST, because each investigation is a paid model call. */
    @PostMapping("/merchants/{merchantId}/investigations")
    public Investigation investigate(@PathVariable String merchantId, @RequestParam LocalDate date, @RequestParam String currency) {
        DailyReport day = ledger.dailyReport(merchantId, date, date).stream()
                .filter(report -> report.currency().equals(currency)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No activity for that day"));
        try {
            return investigator.investigate(merchantId, day);
        } catch (AnthropicException e) {
            log.error("Claude request failed", e);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The investigator is not available", e);
        }
    }
}
