package io.github.akshaycu.paytrace

import io.github.akshaycu.paytrace.Finding.Cause
import io.github.akshaycu.paytrace.PaymentEvent.Type
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.util.UUID

class FindingTest {
    private val day = LocalDate.of(2026, 12, 1)

    // Due: 100.00 - 20.00 - 2.50 = 77.50
    private fun report(paidOut: Long) = DailyReport(day, "EUR", 10_000, 2_000, 250, paidOut)
    private fun entry(type: Type, amount: Long, fee: Long = 0, date: LocalDate = day) = LedgerEntry(UUID.randomUUID(), type, amount, fee, date)
    private fun explains(cause: Cause, paidOut: Long, vararg cited: LedgerEntry) =
        Finding(cause, "", emptyList()).explains(report(paidOut), cited.toList(), cited.toList())

    @Test
    fun `no payout`() {
        assertTrue(explains(Cause.NO_PAYOUT_FOUND, 0))
        assertFalse(explains(Cause.NO_PAYOUT_FOUND, 100))
        assertFalse(explains(Cause.NO_PAYOUT_FOUND, 0, entry(Type.PAYOUT, 7_750, date = day.plusDays(1))))
    }

    @Test
    fun `paid on another day`() {
        assertTrue(explains(Cause.PAID_ON_ANOTHER_DAY, 0, entry(Type.PAYOUT, 7_750, date = day.plusDays(1))))
        assertFalse(explains(Cause.PAID_ON_ANOTHER_DAY, 0, entry(Type.PAYOUT, 7_000, date = day.plusDays(1))))
    }

    @Test
    fun `duplicate payout`() {
        val payout = entry(Type.PAYOUT, 7_750)
        assertTrue(explains(Cause.DUPLICATE_PAYOUT, 15_500, payout, entry(Type.PAYOUT, 7_750)))
        assertFalse(explains(Cause.DUPLICATE_PAYOUT, 15_500, payout))
    }

    @Test
    fun `entry left out`() {
        assertTrue(explains(Cause.ENTRY_LEFT_OUT, 9_750, entry(Type.REFUND, 2_000)))
        assertTrue(explains(Cause.ENTRY_LEFT_OUT, 6_760, entry(Type.PAYMENT, 1_000, 10)))
        assertFalse(explains(Cause.ENTRY_LEFT_OUT, 9_750, entry(Type.REFUND, 1_999)))
    }

    @Test
    fun `unknown is never confirmed`() = assertFalse(explains(Cause.UNKNOWN, 0))
}
