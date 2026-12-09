package poc.report;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Comma-separated values with quoting: a quoted field may hold commas, newlines and doubled quotes.
 * The catalog files are written this way and read back here, so a field containing punctuation
 * never silently splits into two columns.
 */
public final class Csv {

    private Csv() {
    }

    /** Splits the text into rows of raw fields. A trailing newline does not produce an empty row. */
    public static List<List<String>> parse(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean started = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c != '"') {
                    field.append(c);
                } else if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else {
                    quoted = false;
                }
                continue;
            }
            switch (c) {
                case '"' -> {
                    quoted = true;
                    started = true;
                }
                case ',' -> {
                    row.add(field.toString());
                    field.setLength(0);
                    started = true;
                }
                case '\r' -> {
                    // Part of a CRLF pair; the line feed closes the row.
                }
                case '\n' -> {
                    row.add(field.toString());
                    field.setLength(0);
                    rows.add(row);
                    row = new ArrayList<>();
                    started = false;
                }
                default -> {
                    field.append(c);
                    started = true;
                }
            }
        }
        if (started || !row.isEmpty() || field.length() > 0) {
            row.add(field.toString());
            rows.add(row);
        }
        return rows;
    }

    /** Reads a file whose first row names the columns, mapping each later row by column name. */
    public static List<Map<String, String>> read(Path file) {
        List<List<String>> rows = parse(readString(file));
        if (rows.isEmpty()) {
            throw new IllegalStateException("empty file: " + file);
        }
        List<String> header = rows.getFirst();
        List<Map<String, String>> out = new ArrayList<>();
        for (int i = 1; i < rows.size(); i++) {
            List<String> r = rows.get(i);
            Map<String, String> m = new LinkedHashMap<>();
            for (int c = 0; c < header.size(); c++) {
                m.put(header.get(c), c < r.size() ? r.get(c) : "");
            }
            out.add(m);
        }
        return out;
    }

    /** One output row, terminated by a line feed; quotes only the fields that need it. */
    public static String line(List<String> values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(field(values.get(i)));
        }
        return sb.append('\n').toString();
    }

    private static String field(String value) {
        String s = value == null ? "" : value;
        boolean needsQuotes = s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0;
        return needsQuotes ? '"' + s.replace("\"", "\"\"") + '"' : s;
    }

    private static String readString(Path file) {
        try {
            return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
    }
}
