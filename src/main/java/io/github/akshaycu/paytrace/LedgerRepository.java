package io.github.akshaycu.paytrace;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class LedgerRepository {

    private final JdbcClient jdbc;

    public LedgerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Returns false if this event was already recorded, or its shop has been deleted since it was sent. */
    public boolean record(PaymentEvent e) {
        return jdbc.sql("""
                INSERT INTO ledger_entry
                    (event_id, merchant_id, type, amount_cents, fee_cents, currency, business_date, reference)
                SELECT ?, id, ?, ?, ?, ?, ?, ? FROM account WHERE id = ?
                ON CONFLICT (event_id) DO NOTHING
                """)
                .params(e.eventId(), e.type().name(), e.amountCents(),
                        e.feeCents(), e.currency(), e.businessDate(), e.reference(), e.merchantId())
                .update() == 1;
    }

    public List<DailyReport> dailyReport(String merchantId, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT business_date, currency,
                       COALESCE(SUM(amount_cents) FILTER (WHERE type = 'PAYMENT'), 0) AS payments_cents,
                       COALESCE(SUM(amount_cents) FILTER (WHERE type = 'REFUND'), 0)  AS refunds_cents,
                       COALESCE(SUM(amount_cents) FILTER (WHERE type = 'CHARGEBACK'), 0) AS chargebacks_cents,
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
                        rs.getLong("chargebacks_cents"),
                        rs.getLong("fees_cents"),
                        rs.getLong("paid_out_cents")))
                .list();
    }

    /** Matches every deposit to its sales, separately for each currency. */
    Map<String, Reconciler.Result> reconcile(String merchantId) {
        Map<String, List<LedgerEntry>> byCurrency = new TreeMap<>();
        jdbc.sql("""
                SELECT event_id, type, amount_cents, fee_cents, business_date, reference, currency
                FROM ledger_entry
                WHERE merchant_id = :merchant
                ORDER BY business_date, recorded_at, event_id
                """)
                .param("merchant", merchantId)
                .query(rs -> {
                    byCurrency.computeIfAbsent(rs.getString("currency"), c -> new ArrayList<>()).add(new LedgerEntry(
                            rs.getObject("event_id", UUID.class),
                            PaymentEvent.Type.valueOf(rs.getString("type")),
                            rs.getLong("amount_cents"),
                            rs.getLong("fee_cents"),
                            rs.getObject("business_date", LocalDate.class),
                            rs.getString("reference")));
                });
        Map<String, Reconciler.Result> results = new TreeMap<>();
        byCurrency.forEach((currency, entries) -> results.put(currency, Reconciler.reconcile(currency, entries)));
        return results;
    }

    int deleteAll(String merchantId) {
        return jdbc.sql("DELETE FROM ledger_entry WHERE merchant_id = ?").param(merchantId).update();
    }

    int count(String merchantId) {
        return jdbc.sql("SELECT count(*) FROM ledger_entry WHERE merchant_id = ?").param(merchantId).query(Integer.class).single();
    }

    /** Which of these events are already recorded. */
    Set<UUID> recorded(List<UUID> ids) {
        return Set.copyOf(jdbc.sql("SELECT event_id FROM ledger_entry WHERE event_id = ANY(?)")
                .param(ids.toArray(UUID[]::new)).query(UUID.class).list());
    }
}
