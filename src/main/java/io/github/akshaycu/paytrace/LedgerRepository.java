package io.github.akshaycu.paytrace;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class LedgerRepository {

    private final JdbcClient jdbc;

    public LedgerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Returns false if this event was already recorded. */
    public boolean record(PaymentEvent e) {
        return jdbc.sql("""
                INSERT INTO ledger_entry
                    (event_id, merchant_id, type, amount_cents, fee_cents, currency, business_date)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (event_id) DO NOTHING
                """)
                .params(e.eventId(), e.merchantId(), e.type().name(), e.amountCents(),
                        e.feeCents(), e.currency(), e.businessDate())
                .update() == 1;
    }

    public List<DailyReport> dailyReport(String merchantId, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT business_date, currency,
                       COALESCE(SUM(amount_cents) FILTER (WHERE type = 'PAYMENT'), 0) AS payments_cents,
                       COALESCE(SUM(amount_cents) FILTER (WHERE type = 'REFUND'), 0)  AS refunds_cents,
                       SUM(fee_cents)                                                 AS fees_cents,
                       COALESCE(SUM(amount_cents) FILTER (WHERE type = 'PAYOUT'), 0)  AS paid_out_cents
                FROM ledger_entry
                WHERE merchant_id = :merchant AND business_date BETWEEN :from AND :to
                GROUP BY business_date, currency
                ORDER BY business_date, currency
                """)
                .param("merchant", merchantId).param("from", from).param("to", to)
                .query((rs, row) -> new DailyReport(
                        rs.getObject("business_date", LocalDate.class),
                        rs.getString("currency"),
                        rs.getLong("payments_cents"),
                        rs.getLong("refunds_cents"),
                        rs.getLong("fees_cents"),
                        rs.getLong("paid_out_cents")))
                .list();
    }

    public List<LedgerEntry> entries(String merchantId, String currency, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT event_id, type, amount_cents, fee_cents, business_date
                FROM ledger_entry
                WHERE merchant_id = :merchant AND currency = :currency AND business_date BETWEEN :from AND :to
                ORDER BY business_date, recorded_at, event_id
                """)
                .param("merchant", merchantId).param("currency", currency).param("from", from).param("to", to)
                .query((rs, row) -> new LedgerEntry(
                        rs.getObject("event_id", UUID.class),
                        PaymentEvent.Type.valueOf(rs.getString("type")),
                        rs.getLong("amount_cents"),
                        rs.getLong("fee_cents"),
                        rs.getObject("business_date", LocalDate.class)))
                .list();
    }
}
