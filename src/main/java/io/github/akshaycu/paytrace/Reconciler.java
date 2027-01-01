package io.github.akshaycu.paytrace;

import io.github.akshaycu.paytrace.Settlement.Status;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;

/**
 * Matches bank deposits to days of sales in one currency. A deposit can arrive up to a week after the sales and can
 * cover several days, because providers often pay a weekend together.
 */
final class Reconciler {

    static final int MAX_DELAY_DAYS = 7;
    private static final int MAX_DAYS_TOGETHER = 4;

    record Result(List<Settlement> settlements, List<LedgerEntry> unexplainedDeposits) {}

    private static final class Group {
        final int first;
        final int last;
        final List<LedgerEntry> deposits = new ArrayList<>();

        Group(int first, int last) {
            this.first = first;
            this.last = last;
        }
    }

    private final String currency;
    private final TreeMap<LocalDate, List<LedgerEntry>> sales = new TreeMap<>();
    private final List<LedgerEntry> waiting = new ArrayList<>();
    private final List<LocalDate> days;
    private final long[] due;
    private final boolean[] taken;
    private final List<Group> groups = new ArrayList<>();

    private Reconciler(String currency, List<LedgerEntry> entries) {
        this.currency = currency;
        for (LedgerEntry e : entries) {
            if (e.type() == PaymentEvent.Type.PAYOUT) waiting.add(e);
            else sales.computeIfAbsent(e.businessDate(), d -> new ArrayList<>()).add(e);
        }
        waiting.sort(Comparator.comparing(LedgerEntry::businessDate));
        days = List.copyOf(sales.keySet());
        due = days.stream().mapToLong(d -> sales.get(d).stream().mapToLong(LedgerEntry::netCents).sum()).toArray();
        taken = new boolean[due.length];
    }

    static Result reconcile(String currency, List<LedgerEntry> entries) {
        return new Reconciler(currency, entries).run();
    }

    private Result run() {
        LocalDate bankDataUntil = waiting.isEmpty() ? LocalDate.MIN : waiting.getLast().businessDate();

        // Exact matches first, shortest first, so a wrong deposit cannot take days that belong to a right one.
        for (int length = 1; length <= MAX_DAYS_TOGETHER; length++) {
            int size = length;
            waiting.removeIf(deposit -> match(deposit, size, true));
        }
        waiting.removeIf(this::attachDuplicate);
        waiting.removeIf(deposit -> match(deposit, MAX_DAYS_TOGETHER, false));
        for (int i = 0; i < due.length; i++) if (!taken[i]) groups.add(new Group(i, i));

        var settlements = groups.stream().sorted(Comparator.comparingInt(g -> g.first)).map(g -> settle(g, bankDataUntil)).toList();
        return new Result(settlements, List.copyOf(waiting));
    }

    private boolean match(LedgerEntry deposit, int length, boolean exact) {
        int bestFirst = -1;
        int bestLast = -1;
        long smallest = Long.MAX_VALUE;
        for (int size = exact ? length : 1; size <= length; size++) {
            for (int first = 0; first + size <= due.length; first++) {
                int last = first + size - 1;
                if (!available(first, last, deposit.businessDate())) continue;
                long total = 0;
                for (int i = first; i <= last; i++) total += due[i];
                long gap = Math.abs(total - deposit.amountCents());
                // A deposit that is less than half or more than one and a half times the amount due is not a likely match.
                boolean fits = exact ? gap == 0 : total > 0 && gap * 2 <= total;
                if (fits && gap < smallest) {
                    smallest = gap;
                    bestFirst = first;
                    bestLast = last;
                }
            }
        }
        if (bestFirst < 0) return false;
        var group = new Group(bestFirst, bestLast);
        group.deposits.add(deposit);
        groups.add(group);
        for (int i = bestFirst; i <= bestLast; i++) taken[i] = true;
        return true;
    }

    private boolean available(int first, int last, LocalDate deposited) {
        for (int i = first; i <= last; i++) if (taken[i]) return false;
        return !days.get(last).isAfter(deposited) && !days.get(first).isBefore(deposited.minusDays(MAX_DELAY_DAYS));
    }

    private boolean attachDuplicate(LedgerEntry deposit) {
        for (Group g : groups) {
            LedgerEntry paid = g.deposits.getFirst();
            boolean soonAfter = !deposit.businessDate().isAfter(paid.businessDate().plusDays(MAX_DELAY_DAYS));
            if (paid.amountCents() == deposit.amountCents() && soonAfter) {
                g.deposits.add(deposit);
                return true;
            }
        }
        return false;
    }

    private Settlement settle(Group g, LocalDate bankDataUntil) {
        List<LedgerEntry> entries = days.subList(g.first, g.last + 1).stream().flatMap(d -> sales.get(d).stream()).toList();
        long payments = 0;
        long refunds = 0;
        long chargebacks = 0;
        long fees = 0;
        for (LedgerEntry e : entries) {
            switch (e.type()) {
                case PAYMENT -> payments += e.amountCents();
                case REFUND -> refunds += e.amountCents();
                case CHARGEBACK -> chargebacks += e.amountCents();
                case PAYOUT -> { }
            }
            fees += e.feeCents();
        }
        long paid = g.deposits.stream().mapToLong(LedgerEntry::amountCents).sum();
        LocalDate last = days.get(g.last);
        var total = new DailyReport(last, currency, payments, refunds, chargebacks, fees, paid);

        Status status;
        if (g.deposits.isEmpty()) {
            boolean overdue = total.getExpectedPayoutCents() > 0 && !bankDataUntil.isBefore(last.plusDays(MAX_DELAY_DAYS));
            status = overdue ? Status.MISSING : Status.PENDING;
        } else {
            status = switch (total.getStatus()) {
                case BALANCED -> Status.MATCHED;
                case UNDERPAID -> Status.SHORT;
                case OVERPAID -> Status.OVER;
            };
        }
        return new Settlement(days.get(g.first), total, status, entries, List.copyOf(g.deposits));
    }
}
