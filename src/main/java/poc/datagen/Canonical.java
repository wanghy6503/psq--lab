package poc.datagen;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * One spelling for a value, so that two sides can agree on a hash.
 *
 * <p>Object keys are ordered by their UTF-8 bytes, array order is kept, a number is reduced to its
 * shortest exact plain form with a single spelling for zero, a string keeps its characters and
 * escapes only what JSON requires, and a moment in time is written in UTC. A row is a JSON object
 * whose keys are the column names, which is why a column that was never written still takes part:
 * it contributes its name and a null.
 */
public final class Canonical {

    /** A value that is already canonical JSON text and must be embedded as it stands. */
    public record Json(String text) {
        public static final Json EMPTY_OBJECT = new Json("{}");
    }

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final Comparator<String> BYTE_ORDER = Comparator.comparing(
            s -> s.getBytes(StandardCharsets.UTF_8), Canonical::compareBytes);

    private Canonical() {
    }

    /** Canonical JSON text of a single value, by its Java type. */
    public static String value(Object v) {
        return switch (v) {
            case null -> "null";
            case Json j -> j.text();
            case String s -> string(s);
            case Boolean b -> b ? "true" : "false";
            case BigDecimal d -> number(d);
            case Number n -> n.toString();
            case Instant i -> string(timestamp(i));
            case LocalDate d -> string(d.format(DATE));
            default -> throw new IllegalArgumentException("no canonical form for " + v.getClass());
        };
    }

    /** Canonical JSON object built from a map, keys ordered by their UTF-8 bytes. */
    public static String object(Map<String, ?> fields) {
        List<String> keys = new ArrayList<>(fields.keySet());
        keys.sort(BYTE_ORDER);
        StringBuilder out = new StringBuilder("{");
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(string(keys.get(i))).append(':').append(value(fields.get(keys.get(i))));
        }
        return out.append('}').toString();
    }

    /** Canonical JSON array from values that are already canonical text. */
    public static String array(List<String> canonicalElements) {
        return "[" + String.join(",", canonicalElements) + "]";
    }

    /** Canonical JSON object from values that are already canonical text. */
    public static Json objectOfCanonical(Map<String, String> canonicalByKey) {
        List<String> keys = new ArrayList<>(canonicalByKey.keySet());
        keys.sort(BYTE_ORDER);
        StringBuilder out = new StringBuilder("{");
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(string(keys.get(i))).append(':').append(canonicalByKey.get(keys.get(i)));
        }
        return new Json(out.append('}').toString());
    }

    /** Canonical text of one row of a table: its column names mapped to their values. */
    public static String row(Tables.Table table, Object[] values) {
        StringBuilder out = new StringBuilder("{");
        List<Tables.Column> columns = table.columns();
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            order.add(i);
        }
        order.sort(Comparator.comparing(i -> columns.get(i).name(), BYTE_ORDER));
        for (int i = 0; i < order.size(); i++) {
            int c = order.get(i);
            if (i > 0) {
                out.append(',');
            }
            out.append(string(columns.get(c).name())).append(':').append(value(values[c]));
        }
        return out.append('}').toString();
    }

    public static String sha256Hex(String text) {
        return hex(sha256(text.getBytes(StandardCharsets.UTF_8)));
    }

    public static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            out.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return out.toString();
    }

    /**
     * Shortest exact plain form: trailing zeros of the fraction dropped, no exponent, and every
     * zero written the same way whatever scale it arrived with.
     */
    public static String number(BigDecimal d) {
        BigDecimal trimmed = d.stripTrailingZeros();
        if (trimmed.compareTo(BigDecimal.ZERO) == 0) {
            return "0";
        }
        if (trimmed.scale() < 0) {
            trimmed = trimmed.setScale(0);
        }
        return trimmed.toPlainString();
    }

    /** UTC, seconds kept whole unless the moment carries a fraction, trailing zeros dropped. */
    public static String timestamp(Instant i) {
        var t = i.atOffset(ZoneOffset.UTC);
        StringBuilder out = new StringBuilder(32);
        out.append(String.format("%04d-%02d-%02dT%02d:%02d:%02d",
                t.getYear(), t.getMonthValue(), t.getDayOfMonth(),
                t.getHour(), t.getMinute(), t.getSecond()));
        int micros = t.getNano() / 1000;
        if (micros > 0) {
            String frac = String.format("%06d", micros);
            while (frac.endsWith("0")) {
                frac = frac.substring(0, frac.length() - 1);
            }
            out.append('.').append(frac);
        }
        return out.append("+00:00").toString();
    }

    /** A JSON string: only the quote, the backslash and the control characters are escaped. */
    public static String string(String s) {
        StringBuilder out = new StringBuilder(s.length() + 2).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    private static int compareBytes(byte[] a, byte[] b) {
        int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++) {
            int d = (a[i] & 0xFF) - (b[i] & 0xFF);
            if (d != 0) {
                return d;
            }
        }
        return a.length - b.length;
    }

    /** Ordering of text the way a byte-ordered database orders it. */
    public static Comparator<String> byteOrder() {
        return BYTE_ORDER;
    }
}
