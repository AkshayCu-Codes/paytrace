package io.github.akshaycu.paytrace

import com.fasterxml.jackson.databind.JsonNode
import org.apache.kafka.clients.consumer.ConsumerConfig
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.serialization.StringDeserializer
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpStatus
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.time.Duration
import java.util.UUID

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PaymentFlowTest @Autowired constructor(
    private val http: TestRestTemplate,
    private val kafka: KafkaTemplate<String, String>,
) {
    private val merchant = "m-${UUID.randomUUID()}"

    private fun event(type: String, amount: Long, fee: Long = 0, id: UUID = UUID.randomUUID(), currency: String = "EUR") = mapOf(
        "eventId" to id, "merchantId" to merchant, "type" to type, "amountCents" to amount,
        "feeCents" to fee, "currency" to currency, "businessDate" to "2026-12-01",
    )

    private fun post(event: Map<String, Any>) = http.postForEntity("/api/events", event, String::class.java).statusCode

    private fun report(from: String = "2026-12-01", to: String = "2026-12-31") =
        http.getForEntity("/api/merchants/$merchant/report?from=$from&to=$to", JsonNode::class.java)

    private fun eventually(check: () -> Unit) = await().atMost(Duration.ofSeconds(30)).ignoreExceptions().untilAsserted { check() }

    @Test
    fun `reports payments, refunds, fees and payouts for the day`() {
        listOf(event("PAYMENT", 10_000, 250), event("REFUND", 2_000), event("PAYOUT", 7_750))
            .forEach { assertEquals(HttpStatus.ACCEPTED, post(it)) }

        eventually {
            val day = report().body!!.single()
            assertEquals(10_000, day["paymentsCents"].asLong())
            assertEquals(2_000, day["refundsCents"].asLong())
            assertEquals(250, day["feesCents"].asLong())
            assertEquals(7_750, day["paidOutCents"].asLong())
            assertEquals("BALANCED", day["status"].asText())
        }
    }

    @Test
    fun `counts an event once when it is delivered twice`() {
        val payment = event("PAYMENT", 5_000, 100)
        repeat(2) { post(payment) }
        post(event("REFUND", 1)) // same merchant, so it is processed after both deliveries

        eventually {
            val day = report().body!!.single()
            assertEquals(1, day["refundsCents"].asLong())
            assertEquals(5_000, day["paymentsCents"].asLong())
        }
    }

    @Test
    fun `keeps currencies apart`() {
        post(event("PAYMENT", 1_000))
        post(event("PAYMENT", 3_000, currency = "GBP"))

        eventually { assertEquals(listOf("EUR", "GBP"), report().body!!.map { it["currency"].asText() }) }
    }

    @Test
    fun `sends a bad message to the dead-letter topic and carries on`() {
        val bad = """{"merchantId":"$merchant","type":"PAYMENT","amountCents":-5}"""
        kafka.send("payment-events", merchant, bad).get()
        kafka.send("payment-events", merchant, "not json $merchant").get()
        post(event("PAYMENT", 900))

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
    fun `rejects invalid requests`() {
        assertEquals(HttpStatus.BAD_REQUEST, post(event("PAYMENT", 0)))
        assertEquals(HttpStatus.BAD_REQUEST, post(event("PAYMENT", 100, fee = 101)))
        assertEquals(HttpStatus.BAD_REQUEST, post(event("REFUND", 100, fee = 1)))
        assertEquals(HttpStatus.BAD_REQUEST, post(event("PAYMENT", 100, currency = "euro")))
        assertEquals(HttpStatus.BAD_REQUEST, report(from = "2026-12-31", to = "2026-12-01").statusCode)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun services(registry: DynamicPropertyRegistry) =
            LocalServices.properties.forEach { (name, value) -> registry.add(name) { value } }
    }
}
