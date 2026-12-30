package io.github.akshaycu.paytrace;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Pattern;

/** Reads and writes amounts as whole cents. */
final class Money {

    private static final Pattern NUMBER = Pattern.compile("[+-]?\\d[\\d.,]*");

    private Money() {}

    /** Accepts 1,234.56 and 1.234,56, with or without a currency sign. Brackets or a minus mean negative. */
    static long parse(String text) {
        String s = text.replaceAll("[\\s\\u00a0€£$]|EUR|GBP|USD", "").replace('\u2212', '-');
        boolean negative = s.startsWith("(") && s.endsWith(")");
        if (negative) s = s.substring(1, s.length() - 1);
        if (!NUMBER.matcher(s).matches()) throw new IllegalArgumentException("\"" + text + "\" is not an amount");
        int point = Math.max(s.lastIndexOf('.'), s.lastIndexOf(','));
        // A last separator with three digits after it, such as 1,234, groups thousands.
        boolean decimals = point >= 0 && s.length() - point - 1 != 3;
        // 12.345,678 uses both, so the last one should be a decimal point, but three decimals are not an amount.
        if (point >= 0 && !decimals && s.indexOf(s.charAt(point) == '.' ? ',' : '.') >= 0) {
            throw new IllegalArgumentException("\"" + text + "\" is not an amount");
        }
        String whole = (decimals ? s.substring(0, point) : s).replaceAll("[.,]", "");
        String number = decimals ? whole + "." + s.substring(point + 1) + "0" : whole;
        try {
            long cents = new BigDecimal(number).movePointRight(2).longValueExact();
            return negative ? -cents : cents;
        } catch (ArithmeticException | NumberFormatException e) {
            throw new IllegalArgumentException("\"" + text + "\" is not an amount");
        }
    }

    static String format(long cents, String currency) {
        String sign = switch (currency) {
            case "EUR" -> "€";
            case "GBP" -> "£";
            case "USD" -> "$";
            default -> currency + " ";
        };
        return (cents < 0 ? "-" : "") + sign + String.format(Locale.ENGLISH, "%,.2f", BigDecimal.valueOf(Math.abs(cents), 2));
    }
}
