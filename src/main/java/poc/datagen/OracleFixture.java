package poc.datagen;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Boundary cases written out by hand, with the value each one must hold.
 *
 * <p>These exist so that a verification has something to check against other than the generator
 * that produced the data. The expected text, its length in characters and its length in bytes are
 * all stated here; a test asserts the generator produces exactly them, and a loaded database can be
 * asked the same questions.
 *
 * <p>The cases cover what tends to go wrong quietly: an empty string where a missing value was
 * meant, a value exactly at its declared length, characters outside the common range including one
 * from a supplementary plane and one from a private use area, the characters that end a field in
 * comma separated text or a string in JSON, whitespace that a careless import would trim, and
 * numbers at both ends of their declared range.
 */
public final class OracleFixture {

    /** A value a named column of a named customer must hold. */
    public record ColumnCase(long ordinal, String table, String column,
                             String expectedText, int expectedChars, int expectedBytes) {
    }

    /** A value a named attribute of a named customer must hold, in canonical form. */
    public record AttributeCase(long ordinal, String atrno, String expectedCanonical) {
    }

    /** Fifty four Han characters: the exact declared length of the person name column. */
    private static final String NAME_AT_LIMIT = "王".repeat(54);

    /** A supplementary plane character, a private use character and an ordinary one. */
    private static final String RARE_NAME = "𠀋三";

    /** Every character that terminates a field in comma separated text or a string in JSON. */
    private static final String DELIMITER_NAME = "a\"b\\c\n,\td";

    /** Leading and trailing spaces that must survive the round trip untouched. */
    private static final String PADDED_NAME = " 王 ";

    private static final Map<Long, Map<String, Object>> PERSON_OVERRIDES = personOverrides();
    private static final Map<Long, Map<String, String>> ATTRIBUTE_OVERRIDES = attributeOverrides();

    private OracleFixture() {
    }

    /** Applies the hand written values for this ordinal, leaving every other column alone. */
    public static Object[] override(long ordinal, Tables.Table table, Object[] row) {
        if (!Tables.DB_CIFPSN_DDS.qualifiedName().equals(table.qualifiedName())) {
            return row;
        }
        Map<String, Object> overrides = PERSON_OVERRIDES.get(ordinal);
        if (overrides == null) {
            return row;
        }
        Object[] out = row.clone();
        overrides.forEach((column, value) -> out[table.indexOf(column)] = value);
        return out;
    }

    /** The hand written attribute document for this ordinal, when there is one. */
    public static Optional<Map<String, Generator.Attribute>> attributes(long ordinal, char custKind) {
        Map<String, String> wanted = ATTRIBUTE_OVERRIDES.get(ordinal);
        if (wanted == null) {
            return Optional.empty();
        }
        Map<String, Generator.Attribute> out = new LinkedHashMap<>();
        wanted.forEach((atrno, canonical) -> {
            Definitions.Definition d = Definitions.byCode(atrno);
            if (!d.appliesTo(custKind)) {
                throw new IllegalStateException(
                        "boundary case names " + atrno + " which this customer kind cannot carry");
            }
            out.put(atrno, new Generator.Attribute(d, typed(d, canonical), canonical));
        });
        return Optional.of(out);
    }

    public static List<ColumnCase> columnCases() {
        List<ColumnCase> cases = new ArrayList<>();
        PERSON_OVERRIDES.forEach((ordinal, overrides) -> overrides.forEach((column, value) -> {
            if (value instanceof String s) {
                cases.add(new ColumnCase(ordinal, Tables.DB_CIFPSN_DDS.qualifiedName(), column,
                        s, s.codePointCount(0, s.length()),
                        s.getBytes(java.nio.charset.StandardCharsets.UTF_8).length));
            } else {
                String text = value == null ? null : value.toString();
                cases.add(new ColumnCase(ordinal, Tables.DB_CIFPSN_DDS.qualifiedName(), column,
                        text, text == null ? 0 : text.length(),
                        text == null ? 0 : text.length()));
            }
        }));
        return cases;
    }

    public static List<AttributeCase> attributeCases() {
        List<AttributeCase> cases = new ArrayList<>();
        ATTRIBUTE_OVERRIDES.forEach((ordinal, wanted) ->
                wanted.forEach((atrno, canonical) -> cases.add(new AttributeCase(ordinal, atrno, canonical))));
        return cases;
    }

    /** The customer identifier the ordinal of a boundary case belongs to. */
    public static String custId(long ordinal) {
        if (DatasetSpec.isCompany(ordinal)) {
            return "C:" + Generator.companyId(DatasetSpec.companySequence(ordinal));
        }
        return "P:" + Generator.personId(DatasetSpec.personSequence(ordinal));
    }

    private static Map<Long, Map<String, Object>> personOverrides() {
        Map<Long, Map<String, Object>> out = new LinkedHashMap<>();
        // An empty string is a value; the absent address next to it is not the same thing.
        out.put(0L, map("db_cifpsn_name", "", "db_cifpsn_addr", null));
        out.put(1L, map("db_cifpsn_name", NAME_AT_LIMIT));
        out.put(2L, map("db_cifpsn_name", RARE_NAME));
        out.put(3L, map("db_cifpsn_name", DELIMITER_NAME));
        out.put(4L, map("db_cifpsn_zipno1", 999L, "db_cifpsn_zipno2", -99L,
                "db_cifpsn_ludate", 99999999L, "db_cifpsn_luactno", 999999999999L));
        out.put(5L, map("db_cifpsn_zipno1", 0L, "db_cifpsn_zipno2", 0L,
                "db_cifpsn_ludate", -99999999L, "db_cifpsn_luactno", -999999999999L));
        out.put(6L, map("db_cifpsn_name", PADDED_NAME));
        out.put(7L, map("db_cifpsn_email", "e".repeat(40)));
        return Map.copyOf(out);
    }

    private static Map<Long, Map<String, String>> attributeOverrides() {
        String date = firstOfType(Definitions.ValueType.DATE);
        String array = firstOfType(Definitions.ValueType.ARRAY);
        String nullable = firstNullable();
        Map<Long, Map<String, String>> out = new LinkedHashMap<>();
        // A customer with no attributes at all: an empty document, not a missing one.
        out.put(8L, Map.of());
        out.put(10L, Map.of(Definitions.RISK_GRADE, "\"1\"",
                Definitions.ANNUAL_INCOME, "0"));
        out.put(11L, Map.of(Definitions.ANNUAL_INCOME, "99999999.99"));
        // An explicit unknown, which is not the same as the key being absent.
        out.put(12L, Map.of(nullable, "null"));
        // An empty string value, which is not the same as an explicit unknown.
        out.put(13L, Map.of(firstPlainString(), "\"\""));
        out.put(14L, Map.of(date, "\"2024-02-29\""));
        out.put(15L, Map.of(array, "[\"alpha\",\"bravo\",\"charlie\"]"));
        return Map.copyOf(out);
    }

    private static Object typed(Definitions.Definition d, String canonical) {
        if ("null".equals(canonical)) {
            return null;
        }
        return switch (d.valueType()) {
            case STRING -> canonical.substring(1, canonical.length() - 1);
            case NUMBER -> new BigDecimal(canonical);
            case BOOLEAN -> Boolean.valueOf(canonical);
            case DATE -> java.time.LocalDate.parse(canonical.substring(1, canonical.length() - 1));
            case ARRAY, OBJECT -> new Canonical.Json(canonical);
        };
    }

    // The boundary cases all sit on person customers, so a definition qualifies when a person may
    // carry it. The value written against it is still chosen by hand, per value type.
    private static String firstOfType(Definitions.ValueType type) {
        return Definitions.all().stream()
                .filter(d -> d.valueType() == type && d.appliesTo('P') && !d.nullable())
                .findFirst().orElseThrow(() -> new IllegalStateException(
                        "no person attribute of type " + type + " to write a boundary case against"))
                .atrno();
    }

    private static String firstPlainString() {
        return Definitions.all().stream()
                .filter(d -> d.valueType() == Definitions.ValueType.STRING && !d.hasOptions()
                        && d.appliesTo('P') && !d.nullable())
                .findFirst().orElseThrow().atrno();
    }

    private static String firstNullable() {
        return Definitions.all().stream()
                .filter(d -> d.nullable() && d.appliesTo('P'))
                .findFirst().orElseThrow().atrno();
    }

    private static Map<String, Object> map(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.put((String) pairs[i], pairs[i + 1]);
        }
        return out;
    }
}
