package io.github.akshaycu.paytrace;

/** Which column of a file holds what. Null means the file has no such column. */
public record ColumnMapping(String date, String amount, String fee, String type, String status, String reference,
                            String currency, String description, DateOrder dateOrder) {

    public enum DateOrder { DAY_FIRST, MONTH_FIRST }

    boolean isUsableFor(ImportFile.Source source) {
        return date != null && amount != null && (source == ImportFile.Source.SALES || description != null);
    }

    ColumnMapping withDateOrder(DateOrder order) {
        return new ColumnMapping(date, amount, fee, type, status, reference, currency, description, order);
    }
}
