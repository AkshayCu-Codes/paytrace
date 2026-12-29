package io.github.akshaycu.paytrace

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.http.HttpStatus
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.InetSocketAddress
import java.time.LocalDate
import java.util.UUID

/** Uses a stand-in for the Claude API with scripted replies, so the tests are free and repeatable. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PayoutInvestigatorTest @Autowired constructor(
    private val http: TestRestTemplate,
    private val ledger: LedgerRepository,
) {
    private val merchant = "m-${UUID.randomUUID()}"
    private val day = LocalDate.of(2026, 12, 1)

    @BeforeEach
    fun reset() {
        requests.clear()
        replies.clear()
    }

    private fun record(type: PaymentEvent.Type, amount: Long, fee: Long = 0, date: LocalDate = day, owner: String = merchant): String {
        val id = UUID.randomUUID()
        ledger.record(PaymentEvent(id, owner, type, amount, fee, "EUR", date))
        return id.toString()
    }

    private fun investigate() =
        http.postForEntity("/api/merchants/$merchant/investigations?date=$day&currency=EUR", null, JsonNode::class.java)

    private fun toolCall(name: String, input: Map<String, Any>) =
        reply("tool_use", mapOf("type" to "tool_use", "id" to "toolu_1", "name" to name, "input" to input))

    private fun finding(cause: String, vararg evidence: String) = reply(
        "end_turn",
        mapOf("type" to "text", "text" to json.writeValueAsString(mapOf("cause" to cause, "explanation" to "Because.", "evidence" to evidence))),
    )

    private fun reply(stop: String, block: Map<String, Any>) = json.writeValueAsString(
        mapOf(
            "id" to "msg_1", "type" to "message", "role" to "assistant", "model" to "claude-opus-5-6",
            "content" to listOf(block), "stop_reason" to stop, "stop_sequence" to null,
            "usage" to mapOf("input_tokens" to 1, "output_tokens" to 1),
        ),
    )

    private fun toolResult(request: Int) = requests[request]["messages"].last()["content"].single()

    @Test
    fun `confirms a payout dated on another day`() {
        record(PaymentEvent.Type.PAYMENT, 10_000, 250)
        val late = record(PaymentEvent.Type.PAYOUT, 9_750, date = day.plusDays(2))
        replies += toolCall("find_payouts", mapOf("amountCents" to 9_750))
        replies += finding("PAID_ON_ANOTHER_DAY", late)

        val result = investigate().body!!

        assertEquals("CONFIRMED", result["status"].asText())
        assertEquals(late, result["evidence"].single()["eventId"].asText())
        assertTrue(toolResult(1).toString().contains(late))
    }

    @Test
    fun `does not confirm a cause that the ledger contradicts`() {
        record(PaymentEvent.Type.PAYMENT, 10_000, 250)
        val payout = record(PaymentEvent.Type.PAYOUT, 9_000)
        replies += finding("DUPLICATE_PAYOUT", payout)

        assertEquals("NEEDS_REVIEW", investigate().body!!["status"].asText())
    }

    @Test
    fun `does not confirm made-up evidence`() {
        val payment = record(PaymentEvent.Type.PAYMENT, 10_000, 250)
        replies += finding("NO_PAYOUT_FOUND", payment, UUID.randomUUID().toString())

        assertEquals("NEEDS_REVIEW", investigate().body!!["status"].asText())
    }

    @Test
    fun `never shows the model another merchant`() {
        val own = record(PaymentEvent.Type.PAYMENT, 10_000, 250)
        val other = record(PaymentEvent.Type.PAYMENT, 777, owner = "other-$merchant")
        replies += toolCall("list_entries", mapOf("date" to "$day"))
        replies += finding("NO_PAYOUT_FOUND", own)

        assertEquals("CONFIRMED", investigate().body!!["status"].asText())
        assertTrue(toolResult(1).toString().contains(own))
        assertFalse(requests.toString().contains(other))
        assertFalse(requests[0]["tools"].toString().contains("merchantId"))
    }

    @Test
    fun `reports a bad tool call back to the model`() {
        record(PaymentEvent.Type.PAYMENT, 10_000)
        replies += toolCall("list_entries", mapOf("date" to "yesterday"))
        replies += finding("UNKNOWN")

        assertEquals("NEEDS_REVIEW", investigate().body!!["status"].asText())
        assertTrue(toolResult(1)["is_error"].asBoolean())
    }

    @Test
    fun `stops a model that never finishes`() {
        record(PaymentEvent.Type.PAYMENT, 10_000)
        repeat(10) { replies += toolCall("list_entries", mapOf("date" to "$day")) }

        assertEquals("NEEDS_REVIEW", investigate().body!!["status"].asText())
        assertEquals(6, requests.size)
    }

    @Test
    fun `does not call the model for a balanced day`() {
        record(PaymentEvent.Type.PAYMENT, 10_000, 250)
        record(PaymentEvent.Type.PAYOUT, 9_750)

        assertEquals("BALANCED", investigate().body!!["status"].asText())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `answers clearly when Claude is down or the day is empty`() {
        assertEquals(HttpStatus.NOT_FOUND, investigate().statusCode)
        record(PaymentEvent.Type.PAYMENT, 10_000)
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, investigate().statusCode) // no scripted reply, so the stand-in returns 500
    }

    @TestConfiguration
    open class FakeClaude {
        @Bean
        @Primary
        open fun fakeClaude(): AnthropicClient = AnthropicOkHttpClient.builder()
            .apiKey("test").baseUrl("http://localhost:${server.address.port}").maxRetries(0).build()
    }

    companion object {
        private val json = ObjectMapper()
        private val requests = mutableListOf<JsonNode>()
        private val replies = ArrayDeque<String>()
        private val server = HttpServer.create(InetSocketAddress("localhost", 0), 0).apply {
            createContext("/") { exchange ->
                requests.add(json.readTree(exchange.requestBody))
                val body = replies.removeFirstOrNull()
                val bytes = (body ?: """{"type":"error","error":{"type":"api_error","message":"down"}}""").toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(if (body == null) 500 else 200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            start()
        }

        @JvmStatic
        @DynamicPropertySource
        fun services(registry: DynamicPropertyRegistry) =
            LocalServices.properties.forEach { (name, value) -> registry.add(name) { value } }
    }
}
