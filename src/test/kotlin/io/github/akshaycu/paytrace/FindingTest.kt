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
    private fun report(paidOut: Long) = DailyReport(day, "EUR", 10_000, 2_000, 0, 250, paidOut)
    private fun entry(type: Type, amount: Long, fee: Long = 0, date: LocalDate = day) = LedgerEntry(UUID.randomUUID(), type, amount, fee, date, null)
    private fun explains(cause: Cause, paidOut: Long, vararg cited: LedgerEntry) =
        Finding(cause, emptyList()).explains(report(paidOut), cited.toList(), cited.toList())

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
        assertTrue(explains(Cause.ENTRY_LEFT_OUT, 4_800, entry(Type.PAYMENT, 2_000, 50), entry(Type.PAYMENT, 1_020, 20)))
        assertFalse(explains(Cause.ENTRY_LEFT_OUT, 9_750, entry(Type.REFUND, 1_999)))
    }

    @Test
    fun `refund, chargeback or fees taken twice`() {
        assertTrue(explains(Cause.REFUND_TAKEN_TWICE, 5_750, entry(Type.REFUND, 2_000)))
        assertFalse(explains(Cause.REFUND_TAKEN_TWICE, 5_750, entry(Type.PAYMENT, 2_000)))
        assertTrue(explains(Cause.CHARGEBACK_TAKEN_TWICE, 3_750, entry(Type.CHARGEBACK, 2_500, 1_500)))
        assertFalse(explains(Cause.CHARGEBACK_TAKEN_TWICE, 5_250, entry(Type.CHARGEBACK, 2_500, 1_500)), "the fee counts too")
        assertFalse(explains(Cause.CHARGEBACK_TAKEN_TWICE, 3_750, entry(Type.REFUND, 4_000)))
        assertTrue(explains(Cause.FEES_TAKEN_TWICE, 7_500))
        assertFalse(explains(Cause.FEES_TAKEN_TWICE, 7_501))
    }

    @Test
    fun `unknown is never confirmed`() = assertFalse(explains(Cause.UNKNOWN, 0))
}
