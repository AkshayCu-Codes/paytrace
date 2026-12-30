package io.github.akshaycu.paytrace;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class PaymentEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(PaymentEventConsumer.class);

    private final LedgerRepository ledger;
    private final ObjectMapper json;
    private final Validator validator;
    private final MeterRegistry metrics;

    public PaymentEventConsumer(LedgerRepository ledger, ObjectMapper json, Validator validator, MeterRegistry metrics) {
        this.ledger = ledger;
        this.json = json;
        this.validator = validator;
        this.metrics = metrics;
    }

    @KafkaListener(topics = "${paytrace.topic}")
    public void onEvent(String message) throws JsonProcessingException {
        PaymentEvent event = json.readValue(message, PaymentEvent.class);
        // Other producers can write to the topic, so check again here.
        var problems = validator.validate(event);
        if (!problems.isEmpty()) throw new ConstraintViolationException(problems);

        boolean recorded = ledger.record(event);
        metrics.counter("paytrace.events", "result", recorded ? "recorded" : "skipped").increment();
        if (!recorded) log.info("Skipped event {}: already recorded, or its shop was deleted", event.eventId());
    }
}
