package poc.datagen;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The fixed dictionary of attribute definitions every data set is generated against.
 *
 * <p>Two hundred and fifty six definitions: a quota per value type and a quota per customer kind,
 * both exact. Three codes are pinned because the evaluation builds indexes and queries around
 * them, and the remaining codes take what is left of each quota in code order, so the whole table
 * is a function of nothing but this file.
 */
public final class Definitions {

    /** Graded by an option list; carries one of the option codes. */
    public static final String RISK_GRADE = "1016";

    /** A number with two decimal places, given only to person customers. */
    public static final String ANNUAL_INCOME = "1028";

    /** Graded by an option list; given only to company customers. */
    public static final String COMPANY_STATE = "2018";

    public enum ValueType { STRING, NUMBER, BOOLEAN, DATE, ARRAY, OBJECT }

    /**
     * One definition. {@code options} is empty unless the value must be one of a fixed list, in
     * which case the position in the list is part of the option's identity.
     */
    public record Definition(String atrno,
                             ValueType valueType,
                             boolean hasOptions,
                             List<String> options,
                             boolean nullable,
                             char custScope,
                             Integer numericPrecision,
                             Integer numericScale,
                             Integer maxItems,
                             int maxValueBytes,
                             long version) {

        public boolean appliesTo(char custKind) {
            return custScope == 'A' || custScope == custKind;
        }
    }

    private static final List<String> OPTION_CODES = List.of("1", "2", "3", "4", "5");
    private static final List<Definition> ALL = build();
    private static final Map<String, Definition> BY_CODE = index(ALL);

    private Definitions() {
    }

    public static List<Definition> all() {
        return ALL;
    }

    public static Definition byCode(String atrno) {
        Definition d = BY_CODE.get(atrno);
        if (d == null) {
            throw new IllegalArgumentException("no definition for " + atrno);
        }
        return d;
    }

    /** The definitions a customer of this kind may carry, in code order. */
    public static List<Definition> forKind(char custKind) {
        List<Definition> out = new ArrayList<>();
        for (Definition d : ALL) {
            if (d.appliesTo(custKind)) {
                out.add(d);
            }
        }
        return out;
    }

    /** Identifies this dictionary inside a data set identifier. */
    public static String dictionaryHash() {
        StringBuilder parts = new StringBuilder();
        for (Definition d : ALL) {
            parts.append(d.atrno()).append(':').append(d.valueType()).append(':')
                 .append(d.hasOptions()).append(':').append(d.options()).append(':')
                 .append(d.nullable()).append(':').append(d.custScope()).append(':')
                 .append(d.numericPrecision()).append(':').append(d.numericScale()).append(':')
                 .append(d.maxItems()).append(':').append(d.maxValueBytes()).append('|');
        }
        return Canonical.sha256Hex(parts.toString());
    }

    /** The option list of a definition, as the definition document stores it. */
    public static Canonical.Json optionDocument(Definition d) {
        List<String> entries = new ArrayList<>();
        for (int i = 0; i < d.options().size(); i++) {
            Map<String, Object> option = new LinkedHashMap<>();
            option.put("ordinal", (long) (i + 1));
            option.put("code", d.options().get(i));
            option.put("label", "option " + d.options().get(i) + " of " + d.atrno());
            entries.add(Canonical.object(option));
        }
        List<String> permissions = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            Map<String, Object> flag = new LinkedHashMap<>();
            flag.put("ordinal", (long) i);
            flag.put("flag", (long) (i % 2));
            permissions.add(Canonical.object(flag));
        }
        Map<String, String> document = new LinkedHashMap<>();
        document.put("options", Canonical.array(entries));
        document.put("permissions", Canonical.array(permissions));
        return Canonical.objectOfCanonical(document);
    }

    private static List<String> codes() {
        List<String> codes = new ArrayList<>(256);
        for (int i = 0; i < 192; i++) {
            codes.add(String.format("%04d", 1000 + i));
        }
        for (int i = 0; i < 64; i++) {
            codes.add(String.format("%04d", 2000 + i));
        }
        return codes;
    }

    private static List<Definition> build() {
        List<String> codes = codes();

        Map<String, ValueType> type = new LinkedHashMap<>();
        Map<String, Boolean> withOptions = new LinkedHashMap<>();
        Map<String, Character> scope = new LinkedHashMap<>();

        type.put(RISK_GRADE, ValueType.STRING);
        withOptions.put(RISK_GRADE, true);
        scope.put(RISK_GRADE, 'A');
        type.put(ANNUAL_INCOME, ValueType.NUMBER);
        withOptions.put(ANNUAL_INCOME, false);
        scope.put(ANNUAL_INCOME, 'P');
        type.put(COMPANY_STATE, ValueType.STRING);
        withOptions.put(COMPANY_STATE, true);
        scope.put(COMPANY_STATE, 'C');

        // Remaining quota per shape, after the pinned codes have taken theirs.
        List<ValueType> typePool = new ArrayList<>();
        List<Boolean> optionPool = new ArrayList<>();
        fill(typePool, optionPool, ValueType.STRING, true, 64 - 2);
        fill(typePool, optionPool, ValueType.STRING, false, 64);
        fill(typePool, optionPool, ValueType.NUMBER, false, 64 - 1);
        fill(typePool, optionPool, ValueType.BOOLEAN, false, 32);
        fill(typePool, optionPool, ValueType.DATE, false, 16);
        fill(typePool, optionPool, ValueType.ARRAY, false, 8);
        fill(typePool, optionPool, ValueType.OBJECT, false, 8);

        List<Character> scopePool = new ArrayList<>();
        repeat(scopePool, 'A', 128 - 1);
        repeat(scopePool, 'P', 64 - 1);
        repeat(scopePool, 'C', 64 - 1);

        // The value type is taken from its pool along a stride rather than in order. Walking the
        // pool in order would make the type a function of where the code sits, and because the
        // customer scope is taken in order, whole value types would end up available to only one
        // kind of customer. The stride is coprime with the pool, so every slot is still used once.
        int size = typePool.size();
        int stride = 83;
        int t = 0;
        int s = 0;
        for (String code : codes) {
            if (!type.containsKey(code)) {
                int slot = (int) ((long) t * stride % size);
                type.put(code, typePool.get(slot));
                withOptions.put(code, optionPool.get(slot));
                t++;
            }
            if (!scope.containsKey(code)) {
                scope.put(code, scopePool.get(s++));
            }
        }

        List<Definition> out = new ArrayList<>(codes.size());
        for (String code : codes) {
            ValueType vt = type.get(code);
            boolean options = withOptions.get(code);
            // Every fourth definition accepts an explicit unknown, so the null semantics have
            // somewhere legal to be exercised and somewhere legal to be refused.
            boolean nullable = Integer.parseInt(code) % 4 == 0;
            Integer precision = vt == ValueType.NUMBER ? 10 : null;
            Integer scale = vt == ValueType.NUMBER ? 2 : null;
            Integer maxItems = vt == ValueType.ARRAY ? 8 : null;
            int maxBytes = switch (vt) {
                case OBJECT -> 4096;
                case ARRAY -> 1024;
                default -> 256;
            };
            out.add(new Definition(code, vt, options,
                    options ? OPTION_CODES : List.of(),
                    nullable, scope.get(code), precision, scale, maxItems, maxBytes, 1L));
        }
        return List.copyOf(out);
    }

    private static void fill(List<ValueType> types, List<Boolean> options,
                             ValueType type, boolean hasOptions, int count) {
        for (int i = 0; i < count; i++) {
            types.add(type);
            options.add(hasOptions);
        }
    }

    private static void repeat(List<Character> pool, char value, int count) {
        for (int i = 0; i < count; i++) {
            pool.add(value);
        }
    }

    private static Map<String, Definition> index(List<Definition> all) {
        Map<String, Definition> byCode = new LinkedHashMap<>();
        for (Definition d : all) {
            byCode.put(d.atrno(), d);
        }
        return Map.copyOf(byCode);
    }
}
