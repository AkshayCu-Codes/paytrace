package io.github.akshaycu.paytrace

import com.fasterxml.jackson.databind.JsonNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.core.io.ByteArrayResource
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.util.LinkedMultiValueMap
import java.nio.file.Files
import java.nio.file.Path

/** Follows a shop owner from two files to a list of wrong payouts. */
class ImportFlowTest : AppTest() {
    private fun sample(name: String) = Files.readString(Path.of("web/public/samples/$name"))

    private fun send(path: String, text: String, source: String, mapping: JsonNode? = null, provider: String = "") = run {
        val form = LinkedMultiValueMap<String, Any>()
        form.add("file", object : ByteArrayResource(text.toByteArray()) {
            override fun getFilename() = "file.csv"
        })
        form.add("source", source)
        form.add("provider", provider)
        if (mapping != null) form.add("mapping", HttpEntity(mapping, HttpHeaders().apply { contentType = MediaType.APPLICATION_JSON }))
        shop.post("/api/shop$path", form)
    }

    /** Accepts the columns the preview suggests, as the page does. */
    private fun upload(name: String, source: String, provider: String = "") = uploadText(sample(name), source, provider)

    private fun uploadText(text: String, source: String, provider: String = ""): JsonNode {
        val preview = send("/imports/preview", text, source, provider = provider).body!!
        assertEquals("RULES", preview["foundBy"].asText())
        assertEquals(0, preview["problemCount"].asInt())
        return send("/imports", text, source, preview["mapping"], provider).body!!
    }

    private fun overview() = shop.http.getForObject("/api/shop/overview", JsonNode::class.java)!!

    @Test
    fun `finds every mistake in the sample files`() {
        assertTrue(upload("cafe-sales.csv", "SALES")["finished"].asBoolean())
        upload("cafe-bank.csv", "BANK", "Harbour Pay")

        val problems = overview()["settlements"].filter { !it["message"].isNull }
            .map { "${it["to"].asText()} ${it["status"].asText()} ${it["result"]["cause"].asText()}" }

        assertEquals(
            listOf(
                "2026-12-02 SHORT ENTRY_LEFT_OUT",
                "2026-12-08 SHORT REFUND_TAKEN_TWICE",
                "2026-12-10 MISSING NO_PAYOUT_FOUND",
                "2026-12-14 OVER DUPLICATE_PAYOUT",
                "2026-12-16 SHORT null", // two sales left out, which is a case for the AI
            ),
            problems,
        )
        assertEquals("PENDING", overview()["settlements"].last()["status"].asText())
        assertTrue(overview()["unexplainedDeposits"].isEmpty)
        assertTrue(FakeClaude.requests.isEmpty())
    }

    @Test
    fun `uploading a file twice adds nothing, and deleting removes everything`() {
        val first = upload("cafe-sales.csv", "SALES")
        val second = upload("cafe-sales.csv", "SALES")

        assertTrue(first["added"].asInt() > 200)
        assertEquals(0, second["added"].asInt())
        assertEquals(first["added"].asInt(), second["alreadyThere"].asInt())

        shop.delete("/api/shop")
        assertTrue(overview()["settlements"].isEmpty)
    }

    @Test
    fun `explains a chargeback that was taken twice`() {
        val sales = """
            Transaction ID,Date,Type,Status,Amount,Fee,Currency
            CB-201,2026-12-14,PAYMENT,SUCCESSFUL,120.00,2.04,EUR
            CB-202,2026-12-14,PAYMENT,SUCCESSFUL,60.00,1.02,EUR
            CB-203,2026-12-14,CHARGEBACK,SUCCESSFUL,25.00,15.00,EUR
        """.trimIndent()
        assertEquals(3, uploadText(sales, "SALES")["added"].asInt())
        assertEquals(0, uploadText(sales, "SALES")["added"].asInt())
        uploadText("Date,Details,Credit\n2026-12-15,HARBOUR PAY PAYOUT,96.94\n", "BANK", "Harbour Pay")

        val payout = overview()["settlements"].single()
        assertEquals(13_694, payout["dueCents"].asLong())
        assertEquals(2_500, payout["chargebacksCents"].asLong())
        assertEquals(-4_000, payout["differenceCents"].asLong())
        assertEquals("CHARGEBACK_TAKEN_TWICE", payout["result"]["cause"].asText())
        assertTrue(payout["message"].asText().contains("Chargeback of €25.00 on 14 December 2026, with a fee of €15.00, reference CB-203"))
    }

    private val german = "Buchungstag;Umsatz;Gebühr;Kunde\n01.12.2026;1.250,00;21,13;Erika Muster\n"
    private fun guess(date: String) = mapOf(
        "date" to date, "amount" to "Umsatz", "fee" to "Gebühr", "type" to "", "status" to "", "reference" to "", "currency" to "", "description" to "",
    )

    @Test
    fun `asks Claude about unfamiliar columns without sending what is in them`() {
        FakeClaude.answers(guess("Buchungstag"))

        val preview = send("/imports/preview", german, "SALES").body!!

        assertEquals("AI", preview["foundBy"].asText())
        assertEquals(125_000, preview["examples"].single()["amountCents"].asLong())
        assertEquals(2_113, preview["examples"].single()["feeCents"].asLong())
        val sent = FakeClaude.requests.toString()
        assertTrue(sent.contains("Buchungstag"))
        listOf("Erika", "Muster", "1.250").forEach { assertFalse(sent.contains(it), it) }
        assertTrue(overview()["settlements"].isEmpty, "a preview must not save anything")
    }

    @Test
    fun `leaves the columns to the owner when Claude is wrong or away`() {
        FakeClaude.answers(guess("Invented column"))
        assertEquals("NOBODY", send("/imports/preview", german, "SALES").body!!["foundBy"].asText())
        assertEquals("NOBODY", send("/imports/preview", german, "SALES").body!!["foundBy"].asText())
    }

    @Test
    fun `explains why a file cannot be used`() {
        val response = send("/imports/preview", "hello", "SALES")
        assertEquals(HttpStatus.BAD_REQUEST, response.statusCode)
        assertEquals("No table was found in this file.", response.body!!["detail"].asText())
    }
}
