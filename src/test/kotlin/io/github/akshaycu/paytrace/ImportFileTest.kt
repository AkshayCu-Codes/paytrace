package io.github.akshaycu.paytrace

import io.github.akshaycu.paytrace.ColumnMapping.DateOrder
import io.github.akshaycu.paytrace.ImportFile.Source
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.LocalDate

class ImportFileTest {
    private fun file(text: String) = ImportFile.read(text.toByteArray())
    private fun read(text: String, source: Source = Source.SALES, provider: String = ""): RowReader.Result {
        val file = file(text)
        return RowReader.read(file, source, ColumnFinder.byRules(file.columns()), "shop", provider)
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = ["1,234.56|123456", "1.234,56|123456", "€12.5|1250", "(3.00)|-300", "-7|-700", "1,234|123400", "12 EUR|1200"])
    fun `reads amounts`(text: String, cents: Long) = assertEquals(cents, Money.parse(text))

    @Test
    fun `refuses text that is not an amount`() {
        listOf("", "abc", "1.2.x", "12.345,678").forEach { assertThrows(IllegalArgumentException::class.java, { Money.parse(it) }, it) }
    }

    @Test
    fun `finds the table after other lines, with any separator`() {
        val file = file("\ufeffAccount: Shop\n\nDate;Details;Credit\n01/12/2026;X;5,00\n\n")
        assertEquals(listOf("Date", "Details", "Credit"), file.columns())
        assertEquals("5,00", file.rows().single().get("Credit"))
    }

    @Test
    fun `refuses files that are not CSV tables`() {
        listOf("", "Date,Amount", "PK\u0003\u0004").forEach { assertThrows(IllegalArgumentException::class.java) { file(it) } }
    }

    @Test
    fun `reads sales, skips failed ones and reports unclear rows`() {
        val result = read(
            """
            Date,Type,Status,Amount,Fee,Transaction ID
            2026-12-01,PAYMENT,SUCCESSFUL,10.00,0.17,A1
            2026-12-01,PAYMENT,FAILED,99.00,0.00,A2
            2026-12-01,REFUND,SUCCESSFUL,-4.00,0.00,A3
            2026-12-01,MYSTERY,SUCCESSFUL,4.00,0.00,A4
            2026-13-41,PAYMENT,SUCCESSFUL,4.00,0.00,A5
            """.trimIndent(),
        )
        assertEquals(listOf(PaymentEvent.Type.PAYMENT to 1_000L, PaymentEvent.Type.REFUND to 400L), result.events().map { it.type() to it.amountCents() })
        assertEquals(1, result.ignored())
        assertEquals(listOf(5L, 6L), result.problems().map { it.line() })
    }

    @Test
    fun `reads chargebacks, but not ones that were paid back`() {
        val result = read(
            """
            Date,Type,Status,Amount,Fee,Transaction ID
            2026-12-01,CHARGEBACK,SUCCESSFUL,-30.00,15.00,C1
            2026-12-01,Dispute,lost,8.50,15.00,C2
            2026-12-01,chargeback_withdrawal,SUCCESSFUL,5.00,0.00,C3
            2026-12-01,dispute_reversal,SUCCESSFUL,30.00,0.00,C4
            2026-12-01,DISPUTE,Won,30.00,0.00,C5
            2026-12-01,PAYMENT,SUCCESSFUL,8.50,15.00,C6
            """.trimIndent(),
        )
        assertEquals(listOf(3_000L to 1_500L, 850L to 1_500L, 500L to 0L), result.events().map { it.amountCents() to it.feeCents() })
        assertEquals(setOf(PaymentEvent.Type.CHARGEBACK), result.events().map { it.type() }.toSet())
        assertEquals(listOf(5L, 6L, 7L), result.problems().map { it.line() })
    }

    @Test
    fun `reads only the provider's deposits from a bank statement`() {
        val result = read("Date,Details,Debit,Credit\n02/12/2026,ACME PAY,,50.00\n02/12/2026,RENT,900.00,\n02/12/2026,A FRIEND,,20.00\n", Source.BANK, "acme pay")
        assertEquals(5_000, result.events().single().amountCents())
        assertEquals(LocalDate.of(2026, 12, 2), result.events().single().businessDate())
        assertEquals(2, result.ignored())
    }

    @Test
    fun `gives the same row the same ID, but keeps equal sales apart`() {
        val text = "Date,Amount\n2026-12-01,3.50\n2026-12-01,3.50\n"
        val ids = read(text).events().map { it.eventId() }
        assertEquals(2, ids.toSet().size)
        assertEquals(ids, read(text).events().map { it.eventId() })
    }

    @Test
    fun `works out the date order`() {
        assertEquals(DateOrder.DAY_FIRST, RowReader.dateOrder(file("Date,Amount\n02/12/2026,1\n25/12/2026,1"), "Date"))
        assertEquals(DateOrder.MONTH_FIRST, RowReader.dateOrder(file("Date,Amount\n12/02/2026,1\n12/25/2026,1"), "Date"))
        assertEquals(LocalDate.of(2026, 12, 3), RowReader.date("3 Dec 2026", DateOrder.DAY_FIRST))
    }

    @Test
    fun `hides the content of a value`() {
        assertEquals("aaaa a'aaaaa 99/99", ColumnFinder.mask("Seán O'Brien 12/26"))
        assertTrue(ColumnFinder.mask("x".repeat(500)).length <= 40)
    }
}
