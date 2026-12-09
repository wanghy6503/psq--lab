package poc.scenario.functional;

import com.fasterxml.jackson.databind.JsonNode;
import poc.datagen.Definitions;
import poc.infra.Json;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Changing one attribute should change one attribute. This writes to a small document and to one
 * large enough to be stored away from its row, and measures what each change costs: how much write
 * ahead log it produced, whether the row could be updated in place, and whether the document is
 * held outside the row.
 *
 * <p>The large document is the interesting case. Once a document no longer fits beside its row it
 * is stored separately and compressed as a whole, so changing one key rewrites all of it. That is
 * measured here rather than assumed.
 */
public final class UpdateLocality implements Scenario {

    private static final String ACTOR = "SCN-JBN07";
    private static final String RUN = "scenario-jbn-07";
    private static final int LARGE_ATTRIBUTES = 80;

    private final Checks checks = new Checks();
    private final List<Map<String, Object>> measurements = new ArrayList<>();
    private final Map<String, Object> diff = new LinkedHashMap<>();

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
            Fx.createPerson(c, 10);
            Fx.createPerson(c, 11);
            Fx.createPerson(c, 12);
        }
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        String small = Fx.personCustId(10);
        String large = Fx.personCustId(11);
        String repetitive = Fx.personCustId(12);
        Instant now = Instant.now();

        try (Connection app = Fx.as(ctx, "ecif_app");
             Connection ro = Fx.as(ctx, "ecif_ro");
             Connection monitor = Fx.as(ctx, "ecif_monitor")) {

            Map<String, String> smallDoc = Fx.sampleDocument('P');
            Api.upsert(app, Fx.uuidV7(), "seed-small", small, 0L, Fx.document(smallDoc), ACTOR, now, RUN);
            Map<String, String> repetitiveDoc = largeDocument(false);
            Map<String, String> largeDoc = largeDocument(true);
            Api.upsert(app, Fx.uuidV7(), "seed-repetitive", repetitive, 0L,
                    Fx.document(repetitiveDoc), ACTOR, now, RUN);
            Api.upsert(app, Fx.uuidV7(), "seed-large", large, 0L, Fx.document(largeDoc), ACTOR, now, RUN);

            Map<String, Object> sizes = Fx.rows(ro,
                    "SELECT (SELECT pg_column_size(attr_json) FROM ecif.ecif_cust_attr WHERE cust_id = ?) AS small_bytes,"
                    + "     (SELECT octet_length(attr_json::text) FROM ecif.ecif_cust_attr WHERE cust_id = ?) AS small_text_bytes,"
                    + "     (SELECT pg_column_size(attr_json) FROM ecif.ecif_cust_attr WHERE cust_id = ?) AS repetitive_bytes,"
                    + "     (SELECT octet_length(attr_json::text) FROM ecif.ecif_cust_attr WHERE cust_id = ?) AS repetitive_text_bytes,"
                    + "     (SELECT pg_column_size(attr_json) FROM ecif.ecif_cust_attr WHERE cust_id = ?) AS large_bytes,"
                    + "     (SELECT octet_length(attr_json::text) FROM ecif.ecif_cust_attr WHERE cust_id = ?) AS large_text_bytes",
                    small, small, repetitive, repetitive, large, large).getFirst();
            long toastBytes = toastSize(monitor);
            diff.put("document_bytes", sizes);
            diff.put("toast_bytes_after_large_document", toastBytes);
            diff.put("out_of_line", toastBytes > 0);
            ctx.metric("small_document_bytes", sizes.get("small_bytes"));
            ctx.metric("large_document_bytes", sizes.get("large_bytes"));
            long repetitiveStored = ((Number) sizes.get("repetitive_bytes")).longValue();
            long repetitiveText = ((Number) sizes.get("repetitive_text_bytes")).longValue();
            long largeStored = ((Number) sizes.get("large_bytes")).longValue();
            long largeText = ((Number) sizes.get("large_text_bytes")).longValue();
            diff.put("compression", Map.of(
                    "repetitive_text_bytes", repetitiveText, "repetitive_stored_bytes", repetitiveStored,
                    "high_entropy_text_bytes", largeText, "high_entropy_stored_bytes", largeStored,
                    "finding", "a document of repeated text compresses far below the size at which a"
                            + " row stops fitting beside itself, so only content that does not"
                            + " compress reaches that point; document size on its own predicts"
                            + " nothing without the content it is made of"));
            checks.expect(repetitiveStored * 4 < repetitiveText,
                    "a document of repeated text is stored far smaller than it reads: "
                    + repetitiveStored + " against " + repetitiveText + " bytes");
            checks.expect(largeStored > repetitiveStored * 4,
                    "a document whose content does not compress is stored near its full size: "
                    + largeStored + " against " + repetitiveStored + " bytes for the same length");
            checks.expect(toastBytes > 0,
                    "the document that does not compress no longer fits beside its row: "
                    + toastBytes + " bytes are held outside it");

            String firstKey = smallDoc.keySet().iterator().next();
            String optionCode = Definitions.byCode(firstKey).options().getLast();
            String probeCode = Definitions.byCode(firstKey).options().getFirst();

            measurements.add(measure(ctx, app, ro, monitor, "one key of a small document", small,
                    Map.of(firstKey, "\"" + optionCode + "\"")));
            Map<String, String> several = new LinkedHashMap<>();
            smallDoc.entrySet().stream().skip(1).limit(3).forEach(e -> several.put(e.getKey(),
                    bumped(e.getKey(), e.getValue())));
            measurements.add(measure(ctx, app, ro, monitor, "three keys of a small document", small, several));

            String largeKey = largeDoc.keySet().iterator().next();
            measurements.add(measure(ctx, app, ro, monitor, "one key of a large document", large,
                    Map.of(largeKey, bumped(largeKey, largeDoc.get(largeKey)))));

            // Everything the change did not name has to be exactly as it was.
            JsonNode before = Json.parse(Fx.scalarText(ro,
                    "SELECT attr_json::text FROM ecif.ecif_cust_attr WHERE cust_id = ?", small));
            UUID id = Fx.uuidV7();
            String change = "{\"" + firstKey + "\":\"" + probeCode + "\"}";
            String hash = Fx.intentHash("PATCH", small, change, ACTOR);
            long version = Fx.scalarLong(ro, "SELECT attr_version FROM poc.customer_registry WHERE cust_id = ?", small);
            Api.Result once = Api.patch(app, id, hash, small, version, change, ACTOR, now, RUN);
            Api.Result twice = Api.patch(app, id, hash, small, version, change, ACTOR, now, RUN);
            JsonNode after = Json.parse(Fx.scalarText(ro,
                    "SELECT attr_json::text FROM ecif.ecif_cust_attr WHERE cust_id = ?", small));
            List<String> changed = new ArrayList<>();
            before.fieldNames().forEachRemaining(name -> {
                if (!before.path(name).equals(after.path(name))) {
                    changed.add(name);
                }
            });
            diff.put("keys_that_moved", changed);
            diff.put("resend_returned_the_same", once.raw().equals(twice.raw()));
            checks.expect(changed.isEmpty() || changed.equals(List.of(firstKey)),
                    "only the key the change named moved: " + changed);
            checks.safety(once.raw().equals(twice.raw()),
                    "sending the same change twice returns the same result");
            long effects = Fx.scalarLong(ro,
                    "SELECT count(*) FROM poc.customer_attr_audit WHERE request_id = ?", id);
            checks.safety(effects <= 1, "sending the same change twice leaves at most one effect");

            // What the trail recorded about the change.
            Map<String, Object> trail = Fx.rows(ro,
                    "SELECT actor, patch ->> 'operation' AS operation,"
                    + "       patch -> 'definitionVersions' AS definition_versions,"
                    + "       old_version, new_version"
                    + "  FROM poc.customer_attr_audit WHERE cust_id = ? ORDER BY new_version DESC LIMIT 1",
                    small).getFirst();
            diff.put("last_audit", trail);
            checks.expect(ACTOR.equals(trail.get("actor")),
                    "the trail records who made the change");
            checks.expect(String.valueOf(trail.get("definition_versions")).contains(firstKey),
                    "the trail records which version of the definition the value was written against");
        }

        ctx.evidenceJson("update-measurements.json", measurements);
        ctx.evidenceJson("semantic-diff.json", diff);
    }

    /** Applies one change and reports what it cost. */
    private Map<String, Object> measure(ScenarioContext ctx, Connection app, Connection ro,
                                        Connection monitor, String label, String custId,
                                        Map<String, String> values) throws Exception {
        Fx.settleStats(monitor);
        Map<String, Long> before = Fx.tupleStats(monitor, "ecif.ecif_cust_attr");
        long walBefore = Fx.walBytes(monitor);
        long version = Fx.scalarLong(ro, "SELECT attr_version FROM poc.customer_registry WHERE cust_id = ?", custId);
        String change = Fx.document(new LinkedHashMap<>(values));
        Instant started = Instant.now();
        Api.Result result = Api.patch(app, Fx.uuidV7(), Fx.intentHash("PATCH", custId, change, ACTOR),
                custId, version, change, ACTOR, Instant.now(), RUN);
        Duration took = Duration.between(started, Instant.now());
        long walAfter = Fx.walBytes(monitor);
        Fx.settleStats(monitor);
        Map<String, Long> after = Fx.tupleStats(monitor, "ecif.ecif_cust_attr");

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("change", label);
        m.put("keys", values.keySet());
        m.put("status", result.status());
        m.put("row_version", result.rowVersion());
        m.put("wal_bytes", walAfter - walBefore);
        m.put("updates", after.get("n_tup_upd") - before.get("n_tup_upd"));
        m.put("updates_in_place", after.get("n_tup_hot_upd") - before.get("n_tup_hot_upd"));
        m.put("latency_ms", took.toMillis());
        ctx.metric(("wal_bytes_" + label).replace(' ', '_'), walAfter - walBefore);
        return m;
    }

    private static long toastSize(Connection c) throws java.sql.SQLException {
        return Fx.scalarLong(c,
                "SELECT coalesce(pg_relation_size(reltoastrelid), 0) FROM pg_class"
                + " WHERE oid = 'ecif.ecif_cust_attr'::regclass");
    }

    /**
     * A document of the same length twice over: once filled with repeated text, which compresses
     * away to almost nothing, and once with text that does not compress, which is the only kind
     * that reaches the size where a row stops fitting beside itself.
     */
    private static Map<String, String> largeDocument(boolean highEntropy) {
        Map<String, String> out = new LinkedHashMap<>();
        List<Definitions.Definition> pool = Definitions.forKind('P');
        int slot = 0;
        for (Definitions.Definition d : pool) {
            if (out.size() >= LARGE_ATTRIBUTES) {
                break;
            }
            if (d.valueType() == Definitions.ValueType.STRING && !d.hasOptions()) {
                out.put(d.atrno(), "\"" + (highEntropy ? noise(slot++, 200) : "x".repeat(200)) + "\"");
            } else if (d.valueType() == Definitions.ValueType.OBJECT) {
                out.put(d.atrno(), "{\"note\":\"" + (highEntropy ? noise(slot++, 200) : "y".repeat(200)) + "\"}");
            }
        }
        return out;
    }

    /** Text with no repetition for a compressor to find, derived so it is the same every run. */
    private static String noise(int slot, int length) {
        StringBuilder b = new StringBuilder(length);
        long state = 0x9E3779B97F4A7C15L ^ (slot * 0xBF58476D1CE4E5B9L);
        while (b.length() < length) {
            state ^= state << 13;
            state ^= state >>> 7;
            state ^= state << 17;
            String part = Long.toUnsignedString(state, 36);
            b.append(part);
        }
        return b.substring(0, length);
    }

    /** A different legal value for the same attribute, so the change is a real one. */
    private static String bumped(String atrno, String current) {
        Definitions.Definition d = Definitions.byCode(atrno);
        return switch (d.valueType()) {
            case STRING -> d.hasOptions()
                    ? "\"" + d.options().getLast() + "\""
                    : "\"" + (current.contains("zzz") ? "alpha2" : "zzz") + "\"";
            case NUMBER -> current.startsWith("999") ? "123.45" : "999.99";
            case BOOLEAN -> "false".equals(current) ? "true" : "false";
            case DATE -> current.contains("2026-01-15") ? "\"2026-02-16\"" : "\"2026-01-15\"";
            case ARRAY -> current.contains("charlie") ? "[\"alpha\"]" : "[\"alpha\",\"charlie\"]";
            case OBJECT -> current.contains("\"consent\":false")
                    ? "{\"channels\":[\"APP\"],\"consent\":true}"
                    : "{\"channels\":[\"APP\"],\"consent\":false}";
        };
    }

    @Override
    public void cleanup(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
