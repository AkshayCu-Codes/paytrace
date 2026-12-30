package io.github.akshaycu.paytrace;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;

/** A CSV file with its column names found, whatever separator it uses and whatever lines come before the table. */
record ImportFile(List<String> columns, List<Row> rows) {

    enum Source { SALES, BANK }

    record Row(long line, Map<String, String> cells) {
        String get(String column) {
            return column == null ? "" : cells.getOrDefault(column, "").strip();
        }
    }

    static final int MAX_ROWS = 50_000;

    static ImportFile read(byte[] bytes) {
        String text = decode(bytes);
        if (text.indexOf('\0') >= 0 || text.startsWith("PK")) {
            throw new IllegalArgumentException("This is not a CSV file. In Excel, choose Save As and then CSV.");
        }
        List<CSVRecord> records = parse(text, separator(text));
        int header = 0;
        // Bank statements often start with lines such as the account name, so look for the first full line.
        while (header < records.size() && filled(records.get(header)) < 2) header++;
        if (header >= records.size() - 1) throw new IllegalArgumentException("No table was found in this file.");
        if (records.size() - header - 1 > MAX_ROWS) throw new IllegalArgumentException("This file has more than 50,000 rows. Split it by month.");

        List<String> columns = new ArrayList<>();
        for (String name : records.get(header)) {
            String unique = name.isBlank() ? "Column " + (columns.size() + 1) : name.strip();
            for (int n = 2; columns.contains(unique); n++) unique = name.strip() + " (" + n + ")";
            columns.add(unique);
        }
        List<Row> rows = new ArrayList<>();
        for (CSVRecord r : records.subList(header + 1, records.size())) {
            if (filled(r) == 0) continue;
            Map<String, String> cells = new LinkedHashMap<>();
            for (int i = 0; i < Math.min(columns.size(), r.size()); i++) cells.put(columns.get(i), r.get(i));
            rows.add(new Row(r.getRecordNumber(), cells));
        }
        return new ImportFile(columns, rows);
    }

    private static String decode(byte[] bytes) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            text = new String(bytes, Charset.forName("windows-1252"));
        }
        return text.startsWith("\ufeff") ? text.substring(1) : text;
    }

    private static char separator(String text) {
        char best = ',';
        long most = -1;
        String start = text.lines().limit(20).reduce("", (a, b) -> a + b);
        for (char c : new char[] {',', ';', '\t'}) {
            long count = start.chars().filter(x -> x == c).count();
            if (count > most) {
                most = count;
                best = c;
            }
        }
        return best;
    }

    private static List<CSVRecord> parse(String text, char separator) {
        try (var parser = CSVFormat.DEFAULT.builder().setDelimiter(separator).get().parse(new StringReader(text))) {
            return parser.getRecords();
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("This file could not be read as CSV.");
        }
    }

    private static long filled(CSVRecord r) {
        return r.stream().filter(cell -> !cell.isBlank()).count();
    }
}
