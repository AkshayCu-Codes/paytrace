package io.github.akshaycu.paytrace

import io.github.akshaycu.paytrace.Finding.Cause
import io.github.akshaycu.paytrace.PaymentEvent.Type
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.util.UUID

class ReconcilerTest {
    private fun entry(type: Type, day: Int, amount: Long, fee: Long = 0) =
        LedgerEntry(UUID.randomUUID(), type, amount, fee, LocalDate.of(2026, 12, day), null)
    private fun sale(day: Int, amount: Long, fee: Long = 0) = entry(Type.PAYMENT, day, amount, fee)
    private fun deposit(day: Int, amount: Long) = entry(Type.PAYOUT, day, amount)

    /** Each period as "first-last status". */
    private fun statuses(vararg entries: LedgerEntry) = Reconciler.reconcile("EUR", entries.toList()).settlements()
        .map { "${it.from().dayOfMonth}-${it.total().businessDate().dayOfMonth} ${it.status()}" }

    private fun causes(vararg entries: LedgerEntry): List<Cause?> {
        val result = Reconciler.reconcile("EUR", entries.toList())
        return result.settlements().map { Diagnosis.diagnose(it, result.unexplainedDeposits()).cause() }
    }

    @Test
    fun `matches a deposit that arrives the next day or covers a weekend`() {
        assertEquals(listOf("1-1 MATCHED", "4-5 MATCHED"), statuses(sale(1, 1_000, 20), deposit(2, 980), sale(4, 700), sale(5, 800), deposit(7, 1_500)))
    }

    @Test
    fun `gives a wrong deposit to the day it is closest to`() {
        assertEquals(listOf("1-1 MATCHED", "2-2 SHORT", "3-3 MATCHED"),
            statuses(sale(1, 1_000), sale(2, 2_000), sale(3, 3_000), deposit(2, 1_000), deposit(3, 1_900), deposit(4, 3_000)))
    }

    @Test
    fun `waits a week before it calls a payout missing`() {
        assertEquals(listOf("1-1 PENDING"), statuses(sale(1, 1_000)))
        assertEquals("1-1 PENDING", statuses(sale(1, 1_000), sale(6, 50), deposit(7, 50)).first())
        assertEquals("1-1 MISSING", statuses(sale(1, 1_000), sale(7, 50), deposit(8, 50)).first())
    }

    @Test
    fun `never matches a deposit to later sales`() {
        assertEquals(listOf("5-5 PENDING"), statuses(sale(5, 1_000), deposit(4, 1_000)))
    }

    @Test
    fun `names simple causes`() {
        assertEquals(listOf(Cause.DUPLICATE_PAYOUT), causes(sale(1, 1_000), deposit(2, 1_000), deposit(3, 1_000)))
        assertEquals(listOf(Cause.ENTRY_LEFT_OUT), causes(sale(1, 1_000), sale(1, 300, 5), deposit(2, 1_000)))
        assertEquals(listOf(Cause.REFUND_TAKEN_TWICE), causes(sale(1, 1_000), entry(Type.REFUND, 1, 100), deposit(2, 800)))
        assertEquals(listOf(Cause.FEES_TAKEN_TWICE), causes(sale(1, 1_000, 30), deposit(2, 940)))
        assertEquals(Cause.PAID_ON_ANOTHER_DAY, causes(sale(1, 1_000), deposit(12, 1_000)).first())
        assertEquals(Cause.NO_PAYOUT_FOUND, causes(sale(1, 1_000), sale(8, 50), deposit(8, 50)).first())
    }

    @Test
    fun `takes a chargeback and its fee off the payout`() {
        val sales = arrayOf(sale(1, 12_000, 204), sale(1, 6_000, 102))
        val chargeback = entry(Type.CHARGEBACK, 1, 2_500, 1_500)
        assertEquals(listOf("1-1 MATCHED"), statuses(*sales, chargeback, deposit(2, 13_694)))
        assertEquals(listOf(Cause.CHARGEBACK_TAKEN_TWICE), causes(*sales, chargeback, deposit(2, 9_694)))
        assertEquals(listOf(Cause.ENTRY_LEFT_OUT), causes(*sales, chargeback, deposit(2, 17_694)))
    }

    @Test
    fun `carries a chargeback larger than the day's sales into the next payout`() {
        assertEquals(listOf("1-2 MATCHED"), statuses(sale(1, 1_000), entry(Type.CHARGEBACK, 1, 2_000, 1_500), sale(2, 9_000), deposit(3, 6_500)))
    }

    @Test
    fun `keeps a deposit that fits nothing`() {
        val odd = deposit(2, 90_000)
        val result = Reconciler.reconcile("EUR", listOf(sale(1, 1_000), odd))
        assertEquals(listOf(odd), result.unexplainedDeposits())
        assertTrue(result.settlements().single().deposits().isEmpty())
    }
}
