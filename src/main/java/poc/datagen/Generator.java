package poc.datagen;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Builds every row of a data set from the specification alone.
 *
 * <p>A customer's rows depend on the seed and on that customer's ordinal and on nothing else, so a
 * worker can be handed any range of ordinals and the result is the same data set. Identifiers are
 * derived from the ordinal rather than taken from a sequence, which is what keeps account numbers
 * and audit identifiers stable when the number of workers changes.
 */
public final class Generator {

    /** Receives rows as they are produced. */
    public interface RowSink {
        void row(Tables.Table table, Object[] values);
    }

    /** One generated attribute, in every form the three storage shapes need. */
    public record Attribute(Definitions.Definition definition, Object typedValue, String canonicalText) {
        public boolean isNull() {
            return typedValue == null;
        }
    }

    private static final int ACCOUNT_STRIDE = 20;
    private static final int WEBHOOK_COUNT = 20;
    private static final int FILTER_COUNT = 60;
    private static final long SEED_HISTORY_DAYS = 365;

    private final DatasetSpec spec;
    private final Keyed keyed;

    public Generator(DatasetSpec spec) {
        this.spec = spec;
        this.keyed = new Keyed(spec.seed());
    }

    public DatasetSpec spec() {
        return spec;
    }

    // ------------------------------------------------------------------ fixed tables

    /** The tables whose contents do not depend on the number of customers. */
    public void fixedRows(RowSink sink) {
        List<Definitions.Definition> definitions = Definitions.all();
        for (int i = 0; i < definitions.size(); i++) {
            Definitions.Definition d = definitions.get(i);
            Keyed.Stream k = keyed.of("ecif_camr_meta", i);
            Object[] meta = metaRow(d, k);
            sink.row(Tables.ECIF_CAMR_META, meta);

            Canonical.Json document = d.hasOptions()
                    ? Definitions.optionDocument(d)
                    : new Canonical.Json("{\"options\":[],\"permissions\":[]}");
            sink.row(Tables.ECIF_CAMR_JSON, new Object[]{
                    d.atrno(), document, Canonical.sha256Hex(document.text()), spec.baseTime()});

            sink.row(Tables.ATTRIBUTE_DEFINITION_HISTORY, new Object[]{
                    d.atrno(), d.version(),
                    new Canonical.Json(Canonical.row(Tables.ECIF_CAMR_META, meta)),
                    document, spec.baseTime()});
        }

        for (int i = 0; i < WEBHOOK_COUNT; i++) {
            Keyed.Stream k = keyed.of("webhook_registry", i);
            sink.row(Tables.WEBHOOK_REGISTRY, new Object[]{
                    deterministicUuid("webhook", i), "sink " + i, "HTTPS",
                    "https://sink" + i + ".example.test/events",
                    "synthetic-secret-" + k.bounded("secret", 1_000_000),
                    "EXPONENTIAL", "AND", "A", spec.baseTime(), spec.baseTime()});
        }
        for (int i = 0; i < FILTER_COUNT; i++) {
            Keyed.Stream k = keyed.of("webhook_filter", i);
            sink.row(Tables.WEBHOOK_FILTER, new Object[]{
                    deterministicUuid("filter", i), deterministicUuid("webhook", i % WEBHOOK_COUNT),
                    "$." + k.pick("path", Dictionary.TEXT_WORDS), "EQ",
                    k.pick("value", Dictionary.TEXT_WORDS), (long) (i % 100), "A",
                    spec.baseTime(), spec.baseTime()});
        }
    }

    // ------------------------------------------------------------------ one customer

    public void customer(long ordinal, RowSink target) {
        // Under the hand written profile the boundary values replace what the rules would have
        // produced, so the expected value of each case is written down rather than derived.
        RowSink sink = DatasetSpec.PROFILE_ORACLE.equals(spec.profile())
                ? (table, values) -> target.row(table, OracleFixture.override(ordinal, table, values))
                : target;
        boolean company = DatasetSpec.isCompany(ordinal);
        char kind = company ? 'C' : 'P';
        String custId;
        Keyed.Stream k = keyed.of("customer", ordinal);
        Dictionary.City city = Dictionary.city(k, "city");

        if (company) {
            String entpno = companyId(DatasetSpec.companySequence(ordinal));
            custId = "C:" + entpno;
            sink.row(Tables.DB_CIFCMP_DDS, companyRow(entpno, k, city, ordinal));
            sink.row(Tables.CUSTOMER_REGISTRY, new Object[]{custId, "C", null, entpno, 2L});
        } else {
            String pidno = personId(DatasetSpec.personSequence(ordinal));
            custId = "P:" + pidno;
            sink.row(Tables.DB_CIFPSN_DDS, personRow(pidno, k, city, ordinal));
            sink.row(Tables.CUSTOMER_REGISTRY, new Object[]{custId, "P", pidno, null, 2L});
        }

        int accounts = accountCount(k, company);
        for (int a = 0; a < accounts; a++) {
            long accountNo = (ordinal + 1) * ACCOUNT_STRIDE + a;
            Keyed.Stream ak = keyed.of("account", accountNo);
            Dictionary.City accountCity = ak.chance("same_region", 0.8)
                    ? city : Dictionary.city(ak, "other_city");
            if (company) {
                sink.row(Tables.DB_ACTCMP_DDS, companyAccountRow(accountNo, ak, accountCity));
                sink.row(Tables.ACCOUNT_OWNER, new Object[]{custId, "C", accountNo, null, accountNo});
            } else {
                sink.row(Tables.DB_ACTPSN_DDS, personAccountRow(accountNo, ak, accountCity));
                sink.row(Tables.ACCOUNT_OWNER, new Object[]{custId, "P", accountNo, accountNo, null});
            }
        }

        Map<String, Attribute> attributes = attributes(ordinal, kind, k);
        Instant created = spec.baseTime().minus(k.bounded("created_days", (int) SEED_HISTORY_DAYS), ChronoUnit.DAYS);
        Instant updated = spec.baseTime().minus(k.bounded("updated_days",
                1 + k.bounded("updated_span", (int) SEED_HISTORY_DAYS)), ChronoUnit.DAYS);
        if (updated.isBefore(created)) {
            updated = created;
        }

        Canonical.Json document = slimDocument(attributes);
        String documentHash = Canonical.sha256Hex(document.text());
        sink.row(Tables.ECIF_CUST_ATTR, new Object[]{
                custId, document, 2L, documentHash, "SEED", created, updated});

        // Two seeded steps: the document is created empty, then set to its baseline value. The
        // second step is written even for a customer with no attributes, where it records that the
        // empty document is the baseline rather than an accident.
        String emptyHash = Canonical.sha256Hex("{}");
        sink.row(Tables.CUSTOMER_ATTR_AUDIT, new Object[]{
                ordinal * 2 + 1, created, "SEED", null, custId, 0L, 1L, false, true,
                seedPatch("SEED_CREATE", List.of()), null, emptyHash, "SEED"});
        sink.row(Tables.CUSTOMER_ATTR_AUDIT, new Object[]{
                ordinal * 2 + 2, updated, "SEED", null, custId, 1L, 2L, true, true,
                seedPatch("SEED_SET", sortedKeys(attributes)), emptyHash, documentHash, "SEED"});

        // One simulated event for every second customer. Nothing is ever delivered; the status
        // fields are fixture values.
        if (ordinal % 2 == 0 && !attributes.isEmpty()) {
            String atrno = sortedKeys(attributes).get(0);
            Keyed.Stream ek = keyed.of("event", ordinal);
            Instant at = spec.baseTime().minus(ek.bounded("days", (int) SEED_HISTORY_DAYS), ChronoUnit.DAYS);
            Map<String, String> payload = new LinkedHashMap<>();
            payload.put("custId", Canonical.string(custId));
            payload.put("atrno", Canonical.string(atrno));
            payload.put("value", attributes.get(atrno).canonicalText());
            sink.row(Tables.WEBHOOK_EVENT, new Object[]{
                    deterministicUuid("event", ordinal), at,
                    deterministicUuid("webhook", (int) (ordinal % WEBHOOK_COUNT)),
                    custId, atrno, "ATTR_SET", Canonical.objectOfCanonical(payload),
                    "Y", 200L, "FIXTURE", 0L, at});
        }

        if (spec.comparisonModels()) {
            sink.row(Tables.CUST_ATTR_ENVELOPE, new Object[]{
                    custId, envelopeDocument(attributes, updated), 2L, created, updated});
            for (String atrno : sortedKeys(attributes)) {
                sink.row(Tables.CUST_ATTR_VALUE, typedRow(custId, attributes.get(atrno), updated));
            }
        }
    }

    // ------------------------------------------------------------------ attribute values

    /** The attributes a customer carries, by attribute number. */
    public Map<String, Attribute> attributes(long ordinal, char kind, Keyed.Stream k) {
        if (DatasetSpec.PROFILE_ORACLE.equals(spec.profile())) {
            var written = OracleFixture.attributes(ordinal, kind);
            if (written.isPresent()) {
                return written.get();
            }
        }
        Map<String, Attribute> out = new LinkedHashMap<>();
        int count = attributeQuota(ordinal);
        if (count == 0) {
            return out;
        }
        List<Definitions.Definition> pool = Definitions.forKind(kind);
        int[] picks = k.sample("attribute_pick", pool.size(), count);
        Arrays.sort(picks);
        for (int i = 0; i < picks.length; i++) {
            Definitions.Definition d = pool.get(picks[i]);
            out.put(d.atrno(), attributeValue(d, k, i));
        }
        return out;
    }

    /**
     * How many attributes a customer carries. The position inside a fixed block of ten thousand
     * decides the quota, and the mapping from ordinal to position is a bijection, so every block is
     * filled exactly to the intended proportions however the work is split.
     */
    public static int attributeQuota(long ordinal) {
        int position = (int) (((ordinal % 10_000) * 3391L + 1234L) % 10_000L);
        if (position < 500) {
            return 0;
        }
        if (position < 2000) {
            return 8;
        }
        if (position < 8000) {
            return 24;
        }
        if (position < 9500) {
            return 48;
        }
        return 96;
    }

    private Attribute attributeValue(Definitions.Definition d, Keyed.Stream k, int slot) {
        String field = "attr_value";
        if (d.nullable() && k.chance("attr_null_" + slot, 0.02)) {
            return new Attribute(d, null, "null");
        }
        return switch (d.valueType()) {
            case STRING -> {
                if (d.hasOptions()) {
                    String code = d.options().get(k.bounded(field, slot, d.options().size()));
                    yield new Attribute(d, code, Canonical.string(code));
                }
                String text = k.chance("attr_empty_" + slot, 0.01)
                        ? ""
                        : k.pick(field + slot, Dictionary.TEXT_WORDS) + k.bounded(field, slot, 1000);
                yield new Attribute(d, text, Canonical.string(text));
            }
            case NUMBER -> {
                BigDecimal value = Definitions.ANNUAL_INCOME.equals(d.atrno())
                        ? income(k, slot)
                        : BigDecimal.valueOf(k.bounded(field, slot, 1_000_000), 2);
                yield new Attribute(d, value, Canonical.number(value));
            }
            case BOOLEAN -> {
                boolean value = k.chance("attr_bool_" + slot, 0.5);
                yield new Attribute(d, value, value ? "true" : "false");
            }
            case DATE -> {
                LocalDate value = LocalDate.of(2000, 1, 1).plusDays(k.bounded(field, slot, 9000));
                yield new Attribute(d, value, Canonical.string(value.toString()));
            }
            case ARRAY -> {
                int items = 1 + k.bounded("attr_items_" + slot, 3);
                List<String> values = new ArrayList<>();
                List<String> canonical = new ArrayList<>();
                for (int i = 0; i < items; i++) {
                    String item = Dictionary.TEXT_WORDS.get(k.bounded(field, slot * 16 + i,
                            Dictionary.TEXT_WORDS.size()));
                    values.add(item);
                    canonical.add(Canonical.string(item));
                }
                yield new Attribute(d, new Canonical.Json(Canonical.array(canonical)),
                        Canonical.array(canonical));
            }
            case OBJECT -> {
                boolean consent = k.chance("attr_consent_" + slot, 0.7);
                List<String> channels = new ArrayList<>();
                channels.add(Canonical.string("APP"));
                if (k.chance("attr_sms_" + slot, 0.5)) {
                    channels.add(Canonical.string("SMS"));
                }
                Map<String, String> fields = new LinkedHashMap<>();
                fields.put("channels", Canonical.array(channels));
                fields.put("consent", consent ? "true" : "false");
                Canonical.Json value = Canonical.objectOfCanonical(fields);
                yield new Attribute(d, value, value.text());
            }
        };
    }

    /** Income spread over three bands with an upper cut, written with two decimal places. */
    private static BigDecimal income(Keyed.Stream k, int slot) {
        double u = k.unit("income_band", slot);
        double median = u < 0.3 ? 40 : u < 0.75 ? 85 : 50;
        double spread = Math.exp((k.unit("income_spread", slot) - 0.5) * 1.1);
        double value = Math.min(median * spread * 10, 2000);
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP);
    }

    public static Canonical.Json slimDocument(Map<String, Attribute> attributes) {
        Map<String, String> fields = new LinkedHashMap<>();
        attributes.forEach((atrno, a) -> fields.put(atrno, a.canonicalText()));
        return Canonical.objectOfCanonical(fields);
    }

    /** The same values, each wrapped in the bookkeeping the envelope shape repeats per attribute. */
    public static Canonical.Json envelopeDocument(Map<String, Attribute> attributes, Instant updatedAt) {
        Map<String, String> fields = new LinkedHashMap<>();
        attributes.forEach((atrno, a) -> {
            Map<String, String> node = new LinkedHashMap<>();
            node.put("value", a.canonicalText());
            node.put("definitionVersion", Long.toString(a.definition().version()));
            node.put("updatedAt", Canonical.string(Canonical.timestamp(updatedAt)));
            node.put("updatedBy", Canonical.string("SEED"));
            fields.put(atrno, Canonical.objectOfCanonical(node).text());
        });
        return Canonical.objectOfCanonical(fields);
    }

    private static Object[] typedRow(String custId, Attribute a, Instant updatedAt) {
        Object text = null;
        Object number = null;
        Object bool = null;
        Object date = null;
        Object json = null;
        boolean isNull = a.isNull();
        if (!isNull) {
            switch (a.definition().valueType()) {
                case STRING -> text = a.typedValue();
                case NUMBER -> number = a.typedValue();
                case BOOLEAN -> bool = a.typedValue();
                case DATE -> date = a.typedValue();
                case ARRAY, OBJECT -> json = a.typedValue();
            }
        }
        return new Object[]{custId, a.definition().atrno(), a.definition().version(),
                text, number, bool, date, json, isNull, updatedAt, "SEED"};
    }

    private static List<String> sortedKeys(Map<String, Attribute> attributes) {
        List<String> keys = new ArrayList<>(attributes.keySet());
        keys.sort(Canonical.byteOrder());
        return keys;
    }

    private static Canonical.Json seedPatch(String operation, List<String> changedKeys) {
        List<String> canonical = new ArrayList<>();
        changedKeys.forEach(key -> canonical.add(Canonical.string(key)));
        Map<String, String> patch = new LinkedHashMap<>();
        patch.put("operation", Canonical.string(operation));
        patch.put("changedKeys", Canonical.array(canonical));
        patch.put("deletedKeys", "[]");
        patch.put("actor", Canonical.string("SEED"));
        return Canonical.objectOfCanonical(patch);
    }

    // ------------------------------------------------------------------ base table rows

    public static String personId(long sequence) {
        return "T" + String.format(Locale.ROOT, "%09d", sequence + 1);
    }

    public static String companyId(long sequence) {
        return "T" + String.format(Locale.ROOT, "%07d", sequence + 1);
    }

    private int accountCount(Keyed.Stream k, boolean company) {
        double u = k.unit("account_count");
        if (company) {
            return u < 0.40 ? 2 : u < 0.70 ? 4 : u < 0.90 ? 8 : 14;
        }
        return u < 0.50 ? 1 : u < 0.80 ? 2 : u < 0.95 ? 4 : 6;
    }

    private Object[] personRow(String pidno, Keyed.Stream k, Dictionary.City city, long ordinal) {
        Map<String, Object> pinned = new LinkedHashMap<>();
        pinned.put("db_cifpsn_pidno", pidno);
        pinned.put("db_cifpsn_name", Dictionary.personName(k));
        pinned.put("db_cifpsn_addr", Dictionary.address(k, city));
        pinned.put("db_cifpsn_zipno1", (long) city.zip1());
        pinned.put("db_cifpsn_zipno2", (long) k.bounded("zip2", 100));
        pinned.put("db_cifpsn_cphone", Dictionary.phone(k, "cphone"));
        pinned.put("db_cifpsn_email", Dictionary.email(k, "person"));
        pinned.put("db_cifpsn_birday", (long) birthday(k));
        pinned.put("db_cifpsn_cmpname", Dictionary.companyName(k));
        return fill(Tables.DB_CIFPSN_DDS, keyed.of("db_cifpsn_dds", ordinal), pinned);
    }

    private Object[] companyRow(String entpno, Keyed.Stream k, Dictionary.City city, long ordinal) {
        String name = Dictionary.companyName(k);
        Map<String, Object> pinned = new LinkedHashMap<>();
        pinned.put("db_cifcmp_entpno", entpno);
        pinned.put("db_cifcmp_cname", truncate(name, 12));
        pinned.put("db_cifcmp_cname2", name);
        pinned.put("db_cifcmp_name", truncate(name, 26));
        pinned.put("db_cifcmp_addr", Dictionary.address(k, city));
        pinned.put("db_cifcmp_zipno1", (long) city.zip1());
        pinned.put("db_cifcmp_zipno2", (long) k.bounded("zip2", 100));
        pinned.put("db_cifcmp_cphone", Dictionary.phone(k, "cphone"));
        pinned.put("db_cifcmp_email", Dictionary.email(k, "company"));
        return fill(Tables.DB_CIFCMP_DDS, keyed.of("db_cifcmp_dds", ordinal), pinned);
    }

    private Object[] personAccountRow(long accountNo, Keyed.Stream k, Dictionary.City city) {
        Map<String, Object> pinned = new LinkedHashMap<>();
        pinned.put("db_actpsn_actno", accountNo);
        pinned.put("db_actpsn_name", Dictionary.personName(k));
        pinned.put("db_actpsn_addr", Dictionary.address(k, city));
        pinned.put("db_actpsn_zipno1", (long) city.zip1());
        pinned.put("db_actpsn_zipno2", (long) k.bounded("zip2", 100));
        pinned.put("db_actpsn_cphone", Dictionary.phone(k, "cphone"));
        return fill(Tables.DB_ACTPSN_DDS, k, pinned);
    }

    private Object[] companyAccountRow(long accountNo, Keyed.Stream k, Dictionary.City city) {
        Map<String, Object> pinned = new LinkedHashMap<>();
        pinned.put("db_actcmp_actno", accountNo);
        pinned.put("db_actcmp_cmpname", Dictionary.companyName(k));
        pinned.put("db_actcmp_addr", Dictionary.address(k, city));
        pinned.put("db_actcmp_zipno1", (long) city.zip1());
        pinned.put("db_actcmp_zipno2", (long) k.bounded("zip2", 100));
        pinned.put("db_actcmp_cphone", Dictionary.phone(k, "cphone"));
        return fill(Tables.DB_ACTCMP_DDS, k, pinned);
    }

    private Object[] metaRow(Definitions.Definition d, Keyed.Stream k) {
        Tables.Table t = Tables.ECIF_CAMR_META;
        Object[] row = new Object[t.columns().size()];
        Map<String, Object> pinned = new LinkedHashMap<>();
        pinned.put("atrno", d.atrno());
        pinned.put("note", "attribute " + d.atrno());
        pinned.put("pbrno", (long) (1 + k.bounded("pbrno", 900)));
        pinned.put("status", "A");
        pinned.put("version", d.version());
        pinned.put("value_type", d.valueType().name());
        pinned.put("nullable", d.nullable());
        pinned.put("cust_scope", String.valueOf(d.custScope()));
        pinned.put("active", true);
        pinned.put("unit", Definitions.ANNUAL_INCOME.equals(d.atrno()) ? "TEN_THOUSAND" : null);
        pinned.put("numeric_precision", d.numericPrecision() == null ? null : (long) d.numericPrecision());
        pinned.put("numeric_scale", d.numericScale() == null ? null : (long) d.numericScale());
        pinned.put("max_items", d.maxItems() == null ? null : (long) d.maxItems());
        pinned.put("max_value_bytes", (long) d.maxValueBytes());
        pinned.put("created_at", spec.baseTime());
        pinned.put("updated_at", spec.baseTime());
        for (int i = 0; i < t.columns().size(); i++) {
            Tables.Column c = t.columns().get(i);
            row[i] = pinned.containsKey(c.name()) ? pinned.get(c.name()) : synthetic(c, k, false);
        }
        return row;
    }

    /** Fills every column of a table: pinned values where given, derived values everywhere else. */
    private static Object[] fill(Tables.Table table, Keyed.Stream k, Map<String, Object> pinned) {
        Object[] row = new Object[table.columns().size()];
        for (int i = 0; i < table.columns().size(); i++) {
            Tables.Column c = table.columns().get(i);
            row[i] = pinned.containsKey(c.name()) ? pinned.get(c.name()) : synthetic(c, k, true);
        }
        return row;
    }

    /**
     * A value for a column with no business meaning of its own: inside the range its type accepts,
     * and sometimes absent, because a column that is never null never shows what null costs.
     */
    private static Object synthetic(Tables.Column c, Keyed.Stream k, boolean allowNull) {
        String field = "col_" + c.name();
        if (allowNull && k.chance(field + "_null", 0.08)) {
            return null;
        }
        return switch (c.kind()) {
            case TEXT, CHARN -> {
                int size = c.size() == 0 ? 16 : c.size();
                String word = k.pick(field, Dictionary.TEXT_WORDS) + k.bounded(field, 1000);
                yield truncate(word, size);
            }
            case SMALLINT, INTEGER, BIGINT -> {
                if (looksLikeDate(c.name())) {
                    yield (long) dateNumber(k, field);
                }
                long bound = Math.min(c.bound(), 1_000_000L);
                yield (long) k.bounded(field, (int) Math.min(bound, Integer.MAX_VALUE - 1) + 1);
            }
            case NUMERIC -> BigDecimal.valueOf(k.bounded(field, 1_000_000), 2);
            case BOOLEAN -> k.chance(field, 0.5);
            case DATE -> LocalDate.of(2000, 1, 1).plusDays(k.bounded(field, 9000));
            case TIMESTAMPTZ -> Instant.EPOCH.plus(k.bounded(field, 20_000), ChronoUnit.DAYS);
            case JSONB -> Canonical.Json.EMPTY_OBJECT;
        };
    }

    private static boolean looksLikeDate(String column) {
        return column.endsWith("date") || column.endsWith("dt") || column.endsWith("day")
                || column.endsWith("ludate") || column.endsWith("txday");
    }

    private static int dateNumber(Keyed.Stream k, String field) {
        LocalDate d = LocalDate.of(1950, 1, 1).plusDays(k.bounded(field, 27_000));
        return d.getYear() * 10_000 + d.getMonthValue() * 100 + d.getDayOfMonth();
    }

    private static int birthday(Keyed.Stream k) {
        double u = k.unit("age_band");
        int age = u < 0.15 ? 18 + k.bounded("age", 12)
                : u < 0.45 ? 30 + k.bounded("age", 15)
                : u < 0.80 ? 45 + k.bounded("age", 20)
                : 65 + k.bounded("age", 25);
        LocalDate base = LocalDate.ofInstant(DatasetSpec.DEFAULT_BASE_TIME, ZoneOffset.UTC)
                .minusYears(age).minusDays(k.bounded("birth_day", 365));
        return base.getYear() * 10_000 + base.getMonthValue() * 100 + base.getDayOfMonth();
    }

    static String truncate(String value, int maxChars) {
        return value.codePointCount(0, value.length()) <= maxChars
                ? value
                : value.substring(0, value.offsetByCodePoints(0, maxChars));
    }

    /** A stable identifier for a fixture row, derived from its name and ordinal. */
    public static String deterministicUuid(String kind, long ordinal) {
        byte[] digest = Canonical.sha256((kind + ":" + ordinal).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return UUID.nameUUIDFromBytes(digest).toString();
    }
}
