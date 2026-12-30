package io.github.akshaycu.paytrace;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;

/** One or more days of sales, and the bank deposits that paid for them. */
record Settlement(LocalDate from, DailyReport total, Status status, List<LedgerEntry> sales, List<LedgerEntry> deposits) {

    enum Status {
        MATCHED, SHORT, OVER,
        /** The bank data runs well past these days and shows no deposit. */
        MISSING,
        /** The money may still be on its way. */
        PENDING
    }

    boolean isProblem() {
        return status == Status.SHORT || status == Status.OVER || status == Status.MISSING;
    }

    boolean covers(LocalDate date, String currency) {
        return total.currency().equals(currency) && !date.isBefore(from) && !date.isAfter(total.businessDate());
    }

    /** These entries moved onto one date, so that causes can be checked as if for a single day. */
    List<LedgerEntry> asOneDay() {
        return Stream.concat(sales.stream(), deposits.stream()).map(e -> e.on(total.businessDate())).toList();
    }
}
