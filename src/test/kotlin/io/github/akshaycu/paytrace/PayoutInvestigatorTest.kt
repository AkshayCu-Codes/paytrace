package io.github.akshaycu.paytrace

import com.fasterxml.jackson.databind.JsonNode
import io.github.akshaycu.paytrace.PaymentEvent.Type
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpStatus
import java.time.LocalDate
import java.util.UUID

class PayoutInvestigatorTest @Autowired constructor(
    private val http: TestRestTemplate,
    private val ledger: LedgerRepository,
) : AppTest() {
    private val merchant = "m-${UUID.randomUUID()}"
    private val day = LocalDate.of(2026, 12, 1)

    private fun record(type: Type, amount: Long, fee: Long = 0, date: LocalDate = day, owner: String = merchant, reference: String? = null): String {
        val id = UUID.randomUUID()
        ledger.record(PaymentEvent(id, owner, type, amount, fee, "EUR", date, reference))
        return id.toString()
    }

    /** Due 146.25. The deposit of 97.50 leaves out the 30.00 and 20.00 payments, which no single entry explains. */
    private fun twoLeftOut(): List<String> {
        record(Type.PAYMENT, 10_000, 250)
        val ids = listOf(record(Type.PAYMENT, 3_000, 75, reference = "Mary Murphy"), record(Type.PAYMENT, 2_000, 50))
        record(Type.PAYOUT, 9_750, date = day.plusDays(1))
        return ids
    }

    private fun proposes(cause: String, vararg evidence: String) = FakeClaude.answers(mapOf("cause" to cause, "evidence" to evidence))
    private fun investigate() = http.postForEntity("/api/merchants/$merchant/investigations?date=$day&currency=EUR", null, JsonNode::class.java)
    private fun result() = investigate().body!!["result"]

    @Test
    fun `confirms a combination that the figures prove`() {
        val leftOut = twoLeftOut()
        FakeClaude.callsTool("list_entries", mapOf("date" to "$day"))
        proposes("ENTRY_LEFT_OUT", *leftOut.toTypedArray())

        val row = investigate().body!!

        assertEquals("CONFIRMED", row["result"]["status"].asText())
        assertEquals(leftOut.toSet(), row["result"]["evidence"].map { it["eventId"].asText() }.toSet())
        assertTrue(row["message"].asText().contains("€48.75 too little"))
        assertTrue(FakeClaude.toolResult(1).toString().contains(leftOut[0]))
    }

    @Test
    fun `does not confirm half an explanation or made-up evidence`() {
        val leftOut = twoLeftOut()
        proposes("ENTRY_LEFT_OUT", leftOut[0])
        assertEquals("NEEDS_REVIEW", result()["status"].asText())

        proposes("ENTRY_LEFT_OUT", *leftOut.toTypedArray(), UUID.randomUUID().toString())
        assertEquals("NEEDS_REVIEW", result()["status"].asText())
    }

    @Test
    fun `never shows the model another merchant or a reference`() {
        twoLeftOut()
        val other = record(Type.PAYMENT, 777, owner = "other-$merchant")
        FakeClaude.callsTool("list_entries", mapOf("date" to "$day"))
        proposes("UNKNOWN")

        assertEquals("NEEDS_REVIEW", result()["status"].asText())
        val sent = FakeClaude.requests.toString()
        assertFalse(sent.contains(other))
        assertFalse(sent.contains("Murphy"))
        assertFalse(FakeClaude.requests[0]["tools"].toString().contains("merchant_id", ignoreCase = true))
    }

    @Test
    fun `reports a bad tool call back to the model`() {
        twoLeftOut()
        FakeClaude.callsTool("list_entries", mapOf("date" to "yesterday"))
        proposes("UNKNOWN")

        assertEquals("NEEDS_REVIEW", result()["status"].asText())
        assertTrue(FakeClaude.toolResult(1)["is_error"].asBoolean())
    }

    @Test
    fun `stops a model that never finishes`() {
        twoLeftOut()
        repeat(10) { FakeClaude.callsTool("list_entries", mapOf("date" to "$day")) }

        assertEquals("NEEDS_REVIEW", result()["status"].asText())
        assertEquals(6, FakeClaude.requests.size)
    }

    @Test
    fun `solves simple causes without the model`() {
        record(Type.PAYMENT, 10_000, 250)
        val leftOut = record(Type.PAYMENT, 3_000, 75)
        record(Type.PAYOUT, 9_750)

        assertEquals("CONFIRMED", result()["status"].asText())
        assertEquals(leftOut, result()["evidence"].single()["eventId"].asText())
        assertTrue(FakeClaude.requests.isEmpty())
    }

    @Test
    fun `answers clearly when Claude is down or the day is empty`() {
        assertEquals(HttpStatus.NOT_FOUND, investigate().statusCode)
        twoLeftOut()
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, investigate().statusCode) // nothing scripted, so the stand-in returns 500
    }
}
