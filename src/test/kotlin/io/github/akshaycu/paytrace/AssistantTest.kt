package io.github.akshaycu.paytrace

import com.fasterxml.jackson.databind.JsonNode
import io.github.akshaycu.paytrace.PaymentEvent.Type
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.web.client.TestRestTemplate
import java.time.LocalDate
import java.util.UUID

class AssistantTest @Autowired constructor(
    private val http: TestRestTemplate,
    private val ledger: LedgerRepository,
) : AppTest() {
    private val merchant = "m-${UUID.randomUUID()}"

    private fun sale() = ledger.record(PaymentEvent(UUID.randomUUID(), merchant, Type.PAYMENT, 123_456, 2_000, "EUR", LocalDate.of(2026, 12, 1), null))
    private fun ask() = http.postForEntity("/api/merchants/$merchant/questions", mapOf("question" to "What did I sell?"), JsonNode::class.java).body!!
    private fun looksUpTotals() = FakeClaude.callsTool("get_totals", mapOf("from" to "2026-12-01", "to" to "2026-12-31"))

    @Test
    fun `shows an answer whose amounts are in the records`() {
        sale()
        looksUpTotals()
        FakeClaude.answers(mapOf("answer" to "You sold €1,234.56 and paid 20 euro in fees."))

        val reply = ask()

        assertTrue(reply["checked"].asBoolean())
        assertEquals("You sold €1,234.56 and paid 20 euro in fees.", reply["text"].asText())
    }

    @Test
    fun `hides an answer with an amount that is not in the records`() {
        sale()
        looksUpTotals()
        FakeClaude.answers(mapOf("answer" to "You sold €1,300.00."))

        val reply = ask()

        assertFalse(reply["checked"].asBoolean())
        assertFalse(reply["text"].asText().contains("1,300"))
    }

    @Test
    fun `hides an answer given without looking anything up`() {
        sale()
        FakeClaude.answers(mapOf("answer" to "All good."))
        assertFalse(ask()["checked"].asBoolean())
    }

    @Test
    fun `does not call the model when there is nothing to ask about`() {
        assertFalse(ask()["checked"].asBoolean())
        assertTrue(FakeClaude.requests.isEmpty())
    }
}
