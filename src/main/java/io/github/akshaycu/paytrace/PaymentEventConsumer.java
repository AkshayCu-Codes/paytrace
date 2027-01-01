package io.github.akshaycu.paytrace;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.stereotype.Component;

@Component
public class PaymentEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(PaymentEventConsumer.class);

    private final LedgerRepository ledger;
    private final ObjectMapper json;
    private final Validator validator;
    private final Counter recordedEvents;
    private final Counter skippedEvents;

    public PaymentEventConsumer(LedgerRepository ledger, ObjectMapper json, Validator validator, MeterRegistry metrics) {
        this.ledger = ledger;
        this.json = json;
        this.validator = validator;
        // Created at startup, so that monitoring sees them start at zero and does not miss the first events.
        this.recordedEvents = metrics.counter("paytrace.events", "result", "recorded");
        this.skippedEvents = metrics.counter("paytrace.events", "result", "skipped");
    }

    /** Saves many events at a time, because one database round trip for each is slow. */
    @KafkaListener(topics = "${paytrace.topic}", batch = "true")
    public void onEvents(List<String> messages) {
        var events = new ArrayList<PaymentEvent>();
        for (String message : messages) {
            try {
                events.add(read(message));
            } catch (JsonProcessingException | ConstraintViolationException e) {
                save(events);
                // Names the bad message, so that only this one is set aside and the rest are sent again.
                throw new BatchListenerFailedException("Invalid event", e, events.size());
            }
        }
        save(events);
    }

    private PaymentEvent read(String message) throws JsonProcessingException {
        PaymentEvent event = json.readValue(message, PaymentEvent.class);
        // Other producers can write to the topic, so check again here.
        var problems = validator.validate(event);
        if (!problems.isEmpty()) throw new ConstraintViolationException(problems);
        return event;
    }

    private void save(List<PaymentEvent> events) {
        int recorded = ledger.record(events);
        int skipped = events.size() - recorded;
        recordedEvents.increment(recorded);
        skippedEvents.increment(skipped);
        if (skipped > 0) log.info("Skipped {} events: already recorded, or their shop was deleted", skipped);
    }
}
