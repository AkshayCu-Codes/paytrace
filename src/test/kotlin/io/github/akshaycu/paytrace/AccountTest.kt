package io.github.akshaycu.paytrace

import com.fasterxml.jackson.databind.JsonNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import java.time.LocalDate
import java.util.UUID

class AccountTest @Autowired constructor(
    private val ledger: LedgerRepository,
    private val jdbc: JdbcClient,
) : AppTest() {
    private fun sale(owner: String) = ledger.record(
        PaymentEvent(UUID.randomUUID(), owner, PaymentEvent.Type.PAYMENT, 1_000, 20, "EUR", LocalDate.of(2026, 12, 1), null),
    )

    private fun sales(visitor: Visitor) = visitor.http.getForObject("/api/shop/overview", JsonNode::class.java)!!["settlements"].size()

    @Test
    fun `signs up, logs out and logs in again`() {
        assertFalse(visitor().session()["signedIn"].asBoolean())
        assertEquals(shop.email, shop.session()["email"].asText())
        sale(merchant)

        assertEquals(HttpStatus.NO_CONTENT, shop.delete("/api/session"))
        assertEquals(HttpStatus.UNAUTHORIZED, shop.http.getForEntity("/api/shop/overview", String::class.java).statusCode)

        assertEquals(HttpStatus.NO_CONTENT, shop.logIn(email = shop.email.uppercase()).statusCode)
        assertEquals(1, sales(shop))
    }

    @Test
    fun `each shop sees and deletes only its own records`() {
        sale(merchant)
        val stranger = visitor().apply { signUp() }

        assertEquals(0, sales(stranger))
        stranger.delete("/api/shop")
        stranger.delete("/api/account")

        assertEquals(1, sales(shop))
    }

    @Test
    fun `nothing about a shop can be reached without logging in`() {
        val stranger = visitor()
        listOf("/api/shop/overview", "/api/shop/report?from=2026-12-01&to=2026-12-31", "/api/merchants/$merchant/overview", "/actuator/env", "/actuator/prometheus")
            .forEach { assertEquals(HttpStatus.UNAUTHORIZED, stranger.http.getForEntity(it, String::class.java).statusCode, it) }
        listOf("/api/shop/imports", "/api/shop/questions", "/api/shop/investigations")
            .forEach { assertEquals(HttpStatus.UNAUTHORIZED, stranger.post(it).statusCode, it) }
        assertEquals(HttpStatus.UNAUTHORIZED, stranger.delete("/api/account"))
        assertEquals(HttpStatus.OK, stranger.http.getForEntity("/actuator/health", String::class.java).statusCode)
    }

    @Test
    fun `refuses a request that another website could forge`() {
        sale(merchant)
        shop.sendsToken = false

        assertEquals(HttpStatus.FORBIDDEN, shop.delete("/api/account"))
        assertEquals(HttpStatus.FORBIDDEN, visitor().apply { sendsToken = false }.logIn(shop.email).statusCode)
        assertEquals(1, sales(shop))
    }

    @Test
    fun `gives the same answer for a wrong password and an unknown email`() {
        val wrong = visitor().logIn(shop.email, "not the password")
        val unknown = visitor().logIn("nobody-${shop.email}")

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, wrong.statusCode)
        assertEquals(wrong.body, unknown.body)
    }

    @Test
    fun `stops someone guessing a password`() {
        val guesser = visitor()
        repeat(10) { assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, guesser.logIn(shop.email, "guess number $it").statusCode) }

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, guesser.logIn(shop.email).statusCode)
        assertEquals(HttpStatus.NO_CONTENT, visitor().logIn(shop.email).statusCode, "the owner can still log in from elsewhere")
    }

    @Test
    fun `explains what is wrong with a sign-up`() {
        assertEquals(HttpStatus.CONFLICT, visitor().signUp(email = shop.email.uppercase()).statusCode)
        assertEquals(HttpStatus.BAD_REQUEST, visitor().signUp(password = "short").statusCode)
        assertEquals(HttpStatus.BAD_REQUEST, visitor().signUp(password = "é".repeat(40)).statusCode)
        val reply = visitor().signUp(email = "not an email")
        assertEquals("Enter a valid email address and a password of 10 to 72 characters.", reply.body!!["detail"].asText())
    }

    @Test
    fun `stores no readable password, and starts a new session at login`() {
        val hash = accounts.findLogin(shop.email).get().passwordHash
        assertTrue(hash.startsWith("{bcrypt}"))

        val before = shop.cookies["SESSION"]
        shop.logIn()
        assertNotEquals(before, shop.cookies["SESSION"])
    }

    @Test
    fun `deleting an account removes its records and every session`() {
        sale(merchant)
        val phone = visitor().apply { logIn(shop.email) }
        assertTrue(phone.session()["signedIn"].asBoolean())

        assertEquals(HttpStatus.NO_CONTENT, shop.delete("/api/account"))

        assertEquals(0, ledger.count(merchant))
        assertFalse(phone.session()["signedIn"].asBoolean())
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, shop.logIn().statusCode)
    }

    @Test
    fun `a visitor can try the sample, which is gone the next day`() {
        val guest = visitor()
        assertEquals(HttpStatus.CREATED, guest.post("/api/account/demo").statusCode)
        assertTrue(guest.session()["demo"].asBoolean())
        assertEquals(0, sales(guest))
        shop.session()

        val demos = { jdbc.sql("SELECT count(*) FROM account WHERE email IS NULL").query(Int::class.java).single() }
        accounts.deleteOldDemos()
        assertTrue(demos() > 0)
        jdbc.sql("UPDATE account SET created_at = now() - INTERVAL '25 hours'").update()
        accounts.deleteOldDemos()
        assertEquals(0, demos())
        assertTrue(shop.session()["signedIn"].asBoolean())
    }

    @Test
    fun `limits how much AI one shop can use in a day`() {
        sale(merchant)
        fun ask() = shop.post("/api/shop/questions", mapOf("question" to "What did I sell?"))
        repeat(20) {
            FakeClaude.answers(mapOf("answer" to "I do not know."))
            assertEquals(HttpStatus.OK, ask().statusCode)
        }

        val refused = ask()

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, refused.statusCode)
        assertTrue(refused.body!!["detail"].asText().contains("used up"))
        assertEquals(20, FakeClaude.requests.size)
    }
}
