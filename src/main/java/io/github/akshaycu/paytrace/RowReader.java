package io.github.akshaycu.paytrace;

import io.github.akshaycu.paytrace.ColumnMapping.DateOrder;
import io.github.akshaycu.paytrace.ImportFile.Source;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns the rows of a file into payment events. A row that cannot be read is reported, never guessed. */
final class RowReader {

    record Problem(long line, String reason) {}

    record Result(List<PaymentEvent> events, int ignored, List<Problem> problems) {}

    private static final Pattern YEAR_FIRST = Pattern.compile("^(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})(?:\\D.*)?$");
    private static final Pattern YEAR_LAST = Pattern.compile("^(\\d{1,2})[-/.](\\d{1,2})[-/.](\\d{4}|\\d{2})(?:\\D.*)?$");
    private static final Pattern NAMED_MONTH = Pattern.compile("^(\\d{1,2})[ -]([A-Za-z]{3})[a-z]*[ -](\\d{4})(?:\\D.*)?$");
    private static final DateTimeFormatter MONTH_NAME = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private RowReader() {}

    /** {@code provider} is the text that marks the provider's deposits in a bank statement. */
    static Result read(ImportFile file, Source source, ColumnMapping m, String merchantId, String provider) {
        var events = new ArrayList<PaymentEvent>();
        var problems = new ArrayList<Problem>();
        Map<String, Integer> copies = new HashMap<>();
        int ignored = 0;
        for (ImportFile.Row row : file.rows()) {
            try {
                PaymentEvent.Type type = source == Source.SALES ? salesType(row, m) : bankType(row, m, provider);
                if (type == null) {
                    ignored++;
                    continue;
                }
                events.add(event(row, source, m, merchantId, type, copies));
            } catch (IllegalArgumentException | DateTimeException e) {
                problems.add(new Problem(row.line(), e instanceof DateTimeException ? "The date does not exist" : e.getMessage()));
            }
        }
        return new Result(events, ignored, problems);
    }

    /** Null means the row does not concern us, such as a failed payment. */
    private static PaymentEvent.Type salesType(ImportFile.Row row, ColumnMapping m) {
        String status = row.get(m.status()).toLowerCase(Locale.ENGLISH);
        if (status.matches(".*(fail|declin|cancel|void|expired|unsuccessful).*")) return null;
        boolean negative = Money.parse(row.get(m.amount())) < 0;
        String type = row.get(m.type()).toLowerCase(Locale.ENGLISH).replace('_', ' ');
        if (type.isEmpty()) return negative ? PaymentEvent.Type.REFUND : PaymentEvent.Type.PAYMENT;
        if (type.contains("chargeback") || type.contains("dispute")) {
            // This money comes back to the shop, so counting it as a chargeback would take it away twice.
            if ((type + " " + status).matches(".*(revers|refund|return|recover|\\bwon\\b).*")) {
                throw new IllegalArgumentException("Chargebacks that were paid back are not supported yet");
            }
            return PaymentEvent.Type.CHARGEBACK;
        }
        // The bank statement shows what really arrived, so the provider's own payout rows are not used.
        if (type.matches(".*(payout|transfer|deposit|withdrawal).*")) return null;
        if (type.contains("refund")) return PaymentEvent.Type.REFUND;
        if (type.matches(".*(payment|charge|sale|purchase|card).*") && !type.contains("fee")) {
            if (negative) throw new IllegalArgumentException("A sale has a negative amount");
            return PaymentEvent.Type.PAYMENT;
        }
        throw new IllegalArgumentException("Unknown type \"" + row.get(m.type()) + "\"");
    }

    private static PaymentEvent.Type bankType(ImportFile.Row row, ColumnMapping m, String provider) {
        boolean fromProvider = row.get(m.description()).toLowerCase(Locale.ENGLISH).contains(provider.strip().toLowerCase(Locale.ENGLISH));
        String amount = row.get(m.amount());
        return fromProvider && !amount.isEmpty() && Money.parse(amount) > 0 ? PaymentEvent.Type.PAYOUT : null;
    }

    private static PaymentEvent event(ImportFile.Row row, Source source, ColumnMapping m, String merchantId, PaymentEvent.Type type,
                                      Map<String, Integer> copies) {
        long amount = Math.abs(Money.parse(row.get(m.amount())));
        if (amount == 0) throw new IllegalArgumentException("The amount is zero");
        String feeText = source == Source.SALES ? row.get(m.fee()) : "";
        long fee = feeText.isEmpty() ? 0 : Math.abs(Money.parse(feeText));
        if (type == PaymentEvent.Type.REFUND && fee != 0) throw new IllegalArgumentException("Refunds with a fee are not supported yet");
        if (type == PaymentEvent.Type.PAYMENT && fee > amount) throw new IllegalArgumentException("The fee is larger than the amount");
        LocalDate date = date(row.get(m.date()), m.dateOrder());
        String currency = row.get(m.currency()).toUpperCase(Locale.ENGLISH);
        if (currency.isEmpty()) currency = "EUR";
        if (!currency.matches("[A-Z]{3}")) throw new IllegalArgumentException("Unknown currency \"" + currency + "\"");
        String reference = row.get(m.reference());
        if (reference.length() > 100) reference = reference.substring(0, 100);

        // The same row always gets the same ID, so uploading a file twice changes nothing.
        String content = String.join("|", merchantId, source.name(), type.name(), date.toString(), "" + amount, "" + fee, currency, reference);
        // Without a reference, two equal sales on one day are two sales, so they are numbered.
        int copy = reference.isEmpty() ? copies.merge(content, 1, Integer::sum) : 1;
        UUID id = UUID.nameUUIDFromBytes((content + "|" + copy).getBytes(StandardCharsets.UTF_8));
        return new PaymentEvent(id, merchantId, type, amount, fee, currency, date, reference.isEmpty() ? null : reference);
    }

    static LocalDate date(String text, DateOrder order) {
        Matcher m = YEAR_FIRST.matcher(text);
        if (m.matches()) return LocalDate.of(number(m, 1), number(m, 2), number(m, 3));
        m = YEAR_LAST.matcher(text);
        if (m.matches()) {
            int year = number(m, 3) < 100 ? 2000 + number(m, 3) : number(m, 3);
            return order == DateOrder.MONTH_FIRST ? LocalDate.of(year, number(m, 1), number(m, 2)) : LocalDate.of(year, number(m, 2), number(m, 1));
        }
        m = NAMED_MONTH.matcher(text);
        if (m.matches()) {
            String month = m.group(2).substring(0, 1).toUpperCase(Locale.ENGLISH) + m.group(2).substring(1).toLowerCase(Locale.ENGLISH);
            return LocalDate.parse(m.group(1) + " " + month + " " + m.group(3), MONTH_NAME);
        }
        throw new IllegalArgumentException("\"" + text + "\" is not a date");
    }

    private static int number(Matcher m, int group) {
        return Integer.parseInt(m.group(group));
    }

    /** Uses month-first only if day-first cannot be right, because most users are in Ireland. */
    static DateOrder dateOrder(ImportFile file, String column) {
        boolean dayFirstFails = false;
        for (ImportFile.Row row : file.rows()) {
            if (row.get(column).isEmpty()) continue;
            try {
                date(row.get(column), DateOrder.DAY_FIRST);
            } catch (RuntimeException e) {
                dayFirstFails = true;
                try {
                    date(row.get(column), DateOrder.MONTH_FIRST);
                } catch (RuntimeException neither) {
                    return DateOrder.DAY_FIRST;
                }
            }
        }
        return dayFirstFails ? DateOrder.MONTH_FIRST : DateOrder.DAY_FIRST;
    }
}
