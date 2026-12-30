package io.github.akshaycu.paytrace;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class EventPublisher {

    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;
    private final String topic;

    EventPublisher(KafkaTemplate<String, String> kafka, ObjectMapper json, @Value("${paytrace.topic}") String topic) {
        this.kafka = kafka;
        this.json = json;
        this.topic = topic;
    }

    /** Returns only after Kafka confirms every write, so an accepted event is not lost. */
    void publish(List<PaymentEvent> events) {
        try {
            // Keyed by merchant, so one merchant's events stay in order.
            var sent = events.stream().map(e -> kafka.send(topic, e.merchantId(), write(e))).toArray(CompletableFuture[]::new);
            CompletableFuture.allOf(sent).get(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Events not accepted", e);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Events not accepted", e);
        }
    }

    private String write(PaymentEvent event) {
        try {
            return json.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
