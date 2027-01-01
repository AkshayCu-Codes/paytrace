package io.github.akshaycu.paytrace;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.ConstraintViolationException;
import java.time.Duration;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class KafkaConfig {

    @Bean
    NewTopic paymentEvents(@Value("${paytrace.topic}") String topic) {
        return topic(topic);
    }

    @Bean
    NewTopic deadLetters(@Value("${paytrace.topic}") String topic) {
        return topic(topic + "-dlt");
    }

    /** Messages are only needed until they reach the ledger. A short life means deleted data does not linger here. */
    private static NewTopic topic(String name) {
        return TopicBuilder.name(name).partitions(3).replicas(1)
                .config(TopicConfig.RETENTION_MS_CONFIG, "" + Duration.ofDays(1).toMillis())
                .config(TopicConfig.SEGMENT_MS_CONFIG, "" + Duration.ofHours(1).toMillis())
                .build();
    }

    /** Retries temporary failures three times. Bad messages go straight to the dead-letter topic. */
    @Bean
    DefaultErrorHandler errorHandler(KafkaTemplate<String, String> kafka, MeterRegistry metrics) {
        var deadLetters = new DeadLetterPublishingRecoverer(kafka);
        var rejected = metrics.counter("paytrace.events", "result", "rejected");
        var handler = new DefaultErrorHandler((message, error) -> {
            deadLetters.accept(message, error);
            rejected.increment();
        }, new FixedBackOff(1000, 3));
        handler.addNotRetryableExceptions(JsonProcessingException.class, ConstraintViolationException.class);
        return handler;
    }
}
