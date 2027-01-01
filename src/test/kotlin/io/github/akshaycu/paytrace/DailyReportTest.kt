package io.github.akshaycu.paytrace

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.LocalDate

class DailyReportTest {
    // Payments 100.00, refunds 15.00, chargebacks 5.00, fees 2.50, so 77.50 is due.
    @ParameterizedTest
    @CsvSource("7750, 0, BALANCED", "7749, -1, UNDERPAID", "7751, 1, OVERPAID")
    fun `compares the payout with what is due`(paidOut: Long, difference: Long, status: DailyReport.Status) {
        val report = DailyReport(LocalDate.of(2026, 12, 1), "EUR", 10_000, 1_500, 500, 250, paidOut)

        assertEquals(7_750, report.expectedPayoutCents)
        assertEquals(difference, report.differenceCents)
        assertEquals(status, report.status)
    }
}
