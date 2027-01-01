package io.github.akshaycu.paytrace

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import jakarta.validation.Validator
import org.apache.kafka.clients.consumer.ConsumerConfig
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.serialization.StringDeserializer
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.kafka.core.KafkaTemplate
import java.time.Duration
import java.time.LocalDate
import java.util.UUID

class PaymentFlowTest @Autowired constructor(
    private val events: EventPublisher,
    private val validator: Validator,
    private val kafka: KafkaTemplate<String, String>,
    private val ledger: LedgerRepository,
    private val json: ObjectMapper,
) : AppTest() {
    private fun event(type: String, amount: Long, fee: Long = 0, id: UUID = UUID.randomUUID(), currency: String = "EUR") =
        PaymentEvent(id, merchant, PaymentEvent.Type.valueOf(type), amount, fee, currency, LocalDate.of(2026, 12, 1), null)

    private fun send(vararg sent: PaymentEvent) = events.publish(sent.toList())

    private fun report(from: String = "2026-12-01", to: String = "2026-12-31") =
        shop.http.getForEntity("/api/shop/report?from=$from&to=$to", JsonNode::class.java)

    private fun eventually(check: () -> Unit) = await().atMost(Duration.ofSeconds(30)).ignoreExceptions().untilAsserted { check() }

    @Test
    fun `reports payments, refunds, chargebacks, fees and payouts for the day`() {
        send(event("PAYMENT", 10_000, 250), event("REFUND", 2_000), event("CHARGEBACK", 1_000, 1_500), event("PAYOUT", 5_250))

        eventually {
            val day = report().body!!.single()
            assertEquals(10_000, day["paymentsCents"].asLong())
            assertEquals(2_000, day["refundsCents"].asLong())
            assertEquals(1_000, day["chargebacksCents"].asLong())
            assertEquals(1_750, day["feesCents"].asLong())
            assertEquals(5_250, day["paidOutCents"].asLong())
            assertEquals("BALANCED", day["status"].asText())
        }
    }

    @Test
    fun `counts an event once when it is delivered twice`() {
        val payment = event("PAYMENT", 5_000, 100)
        repeat(2) { send(payment) }
        send(event("REFUND", 1)) // same merchant, so it is processed after both deliveries

        eventually {
            val day = report().body!!.single()
            assertEquals(1, day["refundsCents"].asLong())
            assertEquals(5_000, day["paymentsCents"].asLong())
        }
    }

    @Test
    fun `keeps currencies apart`() {
        send(event("PAYMENT", 1_000))
        send(event("PAYMENT", 3_000, currency = "GBP"))

        eventually { assertEquals(listOf("EUR", "GBP"), report().body!!.map { it["currency"].asText() }) }
    }

    @Test
    fun `sends a bad message to the dead-letter topic and carries on`() {
        val bad = """{"merchantId":"$merchant","type":"PAYMENT","amountCents":-5}"""
        kafka.send("payment-events", merchant, bad).get()
        kafka.send("payment-events", merchant, "not json $merchant").get()
        send(event("PAYMENT", 900))

        eventually { assertEquals(900, report().body!!.single()["paymentsCents"].asLong()) }
        val config = mapOf<String, Any>(
            ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG to LocalServices.brokers,
            ConsumerConfig.GROUP_ID_CONFIG to merchant,
            ConsumerConfig.AUTO_OFFSET_RESET_CONFIG to "earliest",
        )
        KafkaConsumer(config, StringDeserializer(), StringDeserializer()).use { consumer ->
            consumer.subscribe(listOf("payment-events-dlt"))
            val seen = mutableListOf<String>()
            eventually {
                consumer.poll(Duration.ofMillis(200)).forEach { seen += it.value() }
                assertTrue(seen.containsAll(listOf(bad, "not json $merchant")))
            }
        }
    }

    @Test
    fun `keeps every good event around a bad one`() {
        val good = List(600) { event("PAYMENT", 100) }
        send(*good.take(300).toTypedArray())
        kafka.send("payment-events", merchant, "not json either $merchant").get()
        send(*good.drop(300).toTypedArray())

        eventually { assertEquals(60_000, report().body!!.single()["paymentsCents"].asLong()) }
    }

    @Test
    fun `does not bring back a deleted shop when its events arrive late`() {
        val late = event("PAYMENT", 5_000)
        val deleted = merchant
        assertEquals(HttpStatus.NO_CONTENT, shop.delete("/api/account"))

        send(late)
        val other = visitor().apply { signUp() }
        // The same key goes to the same partition, so the late event has been handled once this one is recorded.
        kafka.send("payment-events", deleted, json.writeValueAsString(PaymentEvent(UUID.randomUUID(), accounts.findLogin(other.email).get().id,
            PaymentEvent.Type.PAYMENT, 700, 0, "EUR", LocalDate.of(2026, 12, 1), null))).get()

        eventually { assertEquals(1, other.http.getForObject("/api/shop/overview", JsonNode::class.java)!!["settlements"].size()) }
        assertEquals(0, ledger.count(deleted))
    }

    @Test
    fun `rejects invalid events`() {
        fun valid(event: PaymentEvent) = validator.validate(event).isEmpty()
        assertTrue(valid(event("PAYMENT", 100, fee = 100)))
        assertFalse(valid(event("PAYMENT", 0)))
        assertFalse(valid(event("PAYMENT", 100, fee = 101)))
        assertFalse(valid(event("REFUND", 100, fee = 1)))
        assertTrue(valid(event("CHARGEBACK", 100, fee = 1_500)))
        assertFalse(valid(event("PAYMENT", 100, currency = "euro")))
        assertEquals(HttpStatus.BAD_REQUEST, report(from = "2026-12-31", to = "2026-12-01").statusCode)
    }
}
