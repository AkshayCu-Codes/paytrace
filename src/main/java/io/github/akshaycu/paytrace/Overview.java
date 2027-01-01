package io.github.akshaycu.paytrace;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Everything the dashboard shows for one shop. */
public record Overview(List<Totals> totals, List<Row> settlements, List<LedgerEntry> unexplainedDeposits) {

    public record Totals(String currency, long dueCents, long receivedCents, long feesCents, long shortCents, long overCents, long pendingCents) {}

    public record Row(LocalDate from, LocalDate to, String currency, long paymentsCents, long refundsCents, long chargebacksCents,
                      long feesCents, long dueCents, long receivedCents, long differenceCents, Settlement.Status status, List<LocalDate> depositDates,
                      Investigation result, String message) {}

    static Overview of(Map<String, Reconciler.Result> byCurrency) {
        var totals = new ArrayList<Totals>();
        var rows = new ArrayList<Row>();
        var unexplained = new ArrayList<LedgerEntry>();
        byCurrency.forEach((currency, result) -> {
            long due = 0;
            long received = 0;
            long fees = 0;
            long shortBy = 0;
            long over = 0;
            long pending = 0;
            for (Settlement s : result.settlements()) {
                Row row = row(s, Diagnosis.diagnose(s, result.unexplainedDeposits()));
                rows.add(row);
                due += row.dueCents();
                received += row.receivedCents();
                fees += row.feesCents();
                // Money that arrived late is a problem, but it is not owed.
                boolean arrivedLate = row.result().cause() == Finding.Cause.PAID_ON_ANOTHER_DAY;
                switch (s.status()) {
                    case SHORT, MISSING -> shortBy += arrivedLate ? 0 : -row.differenceCents();
                    case OVER -> over += row.differenceCents();
                    case PENDING -> pending += row.dueCents();
                    case MATCHED -> { }
                }
            }
            totals.add(new Totals(currency, due, received, fees, shortBy, over, pending));
            unexplained.addAll(result.unexplainedDeposits());
        });
        return new Overview(totals, rows, unexplained);
    }

    static Row row(Settlement s, Investigation result) {
        DailyReport t = s.total();
        return new Row(s.from(), t.businessDate(), t.currency(), t.paymentsCents(), t.refundsCents(), t.chargebacksCents(),
                t.feesCents(), t.getExpectedPayoutCents(), t.paidOutCents(), t.getDifferenceCents(), s.status(), s.deposits().stream().map(LedgerEntry::businessDate).toList(),
                result, s.isProblem() ? Diagnosis.message(s, result) : null);
    }
}
