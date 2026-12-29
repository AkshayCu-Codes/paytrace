package io.github.akshaycu.paytrace

import com.fasterxml.jackson.databind.ObjectMapper
import io.github.akshaycu.paytrace.PaymentEvent.Type.PAYMENT
import io.github.akshaycu.paytrace.PaymentEvent.Type.PAYOUT
import io.github.akshaycu.paytrace.PaymentEvent.Type.REFUND
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.springframework.boot.SpringApplication
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker
import java.time.LocalDate
import java.util.UUID

/** Real PostgreSQL and Kafka, started inside the test run, so Docker is not needed. */
object LocalServices {
    private val postgres: EmbeddedPostgres = EmbeddedPostgres.start()
    private val kafka = EmbeddedKafkaKraftBroker(1, 3).apply { afterPropertiesSet() }

    val brokers: String get() = kafka.brokersAsString

    val properties: Map<String, String> = mapOf(
        "spring.datasource.url" to postgres.getJdbcUrl("postgres", "postgres"),
        "spring.datasource.username" to "postgres",
        "spring.datasource.password" to "postgres",
        "spring.kafka.bootstrap-servers" to kafka.brokersAsString,
    )
}

/** Runs the whole application locally with a few example days for merchant cafe-1: see the README. */
fun main() {
    val app = SpringApplication(PaytraceApplication::class.java).run(*LocalServices.properties.map { "--${it.key}=${it.value}" }.toTypedArray())
    val kafka = app.getBean(KafkaTemplate::class.java) as KafkaTemplate<String, String>
    val json = app.getBean(ObjectMapper::class.java)
    val topic = app.environment.getRequiredProperty("paytrace.topic")
    demoEvents().forEach { kafka.send(topic, it.merchantId, json.writeValueAsString(it)).get() }
}

private fun demoEvents(): List<PaymentEvent> {
    fun event(day: Int, type: PaymentEvent.Type, amountCents: Long, feeCents: Long = 0) =
        PaymentEvent(UUID.randomUUID(), "cafe-1", type, amountCents, feeCents, "EUR", LocalDate.of(2026, 12, day))
    return listOf(
        // 1 December: paid correctly.
        event(1, PAYMENT, 10_000, 250), event(1, PAYMENT, 4_000, 100), event(1, PAYOUT, 13_650),
        // 2 December: the payout ignored a refund, so the merchant was overpaid.
        event(2, PAYMENT, 8_000, 200), event(2, PAYMENT, 6_000, 150), event(2, REFUND, 2_500), event(2, PAYOUT, 13_650),
        // 3 December: one payment was left out of the payout, so the merchant was underpaid.
        event(3, PAYMENT, 12_000, 300), event(3, PAYMENT, 5_000, 125), event(3, PAYOUT, 11_700),
    )
}
