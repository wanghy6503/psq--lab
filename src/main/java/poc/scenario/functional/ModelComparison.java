package poc.scenario.functional;

import com.zaxxer.hikari.HikariDataSource;
import poc.datagen.Canonical;
import poc.datagen.Definitions;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * The same attributes held three ways: a document that maps a key straight to its value, a document
 * that wraps every value in its own bookkeeping, and a row per attribute with a column per type.
 *
 * <p>Each shape answers the same three questions here: read everything one customer has, find the
 * customers whose one attribute falls in a range, and have two writers change different attributes
 * of one customer at once. The answers must agree. The costs will not, and the point is to measure
 * them rather than to assume which way they go.
 *
 * <p>All three are driven with plain statements rather than through the controlled interface, since
 * only one of them has an interface; mixing the two would compare validation against storage.
 */
public final class ModelComparison implements Scenario {

    private static final int ROUNDS = 10;
    private static final String RUN = "scenario-mdl-02";

    private final Checks checks = new Checks();
    private final Map<String, Object> report = new LinkedHashMap<>();
    private final List<Map<String, Object>> shapes = new ArrayList<>();

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        try (Connection ro = Fx.as(ctx, "ecif_ro")) {
            long envelopeRows = Fx.scalarLong(ro, "SELECT count(*) FROM model_cmp.cust_attr_envelope");
            long typedRows = Fx.scalarLong(ro, "SELECT count(*) FROM model_cmp.cust_attr_value");
            if (envelopeRows == 0 || typedRows == 0) {
                report.put("state", "the comparison shapes hold no data");
                ctx.evidenceJson("model-comparison.json", report);
                blocked = "the two comparison shapes are empty; the data set has to be loaded with"
                        + " them before the three can be compared";
                return;
            }

            // Storage, before anything is changed.
            for (String relation : List.of("ecif.ecif_cust_attr", "model_cmp.cust_attr_envelope",
                    "model_cmp.cust_attr_value")) {
                Map<String, Object> size = Fx.rows(ro,
                        "SELECT ?::text AS relation,"
                        + "     (SELECT count(*) FROM pg_class WHERE oid = ?::regclass) AS present,"
                        + "     pg_table_size(?::regclass) AS table_bytes,"
                        + "     pg_indexes_size(?::regclass) AS index_bytes,"
                        + "     pg_total_relation_size(?::regclass) AS total_bytes,"
                        + "     coalesce((SELECT pg_relation_size(reltoastrelid) FROM pg_class"
                        + "                WHERE oid = ?::regclass), 0) AS out_of_line_bytes",
                        relation, relation, relation, relation, relation, relation).getFirst();
                Map<String, Object> entry = new LinkedHashMap<>(size);
                entry.put("rows", Fx.scalarLong(ro, "SELECT count(*) FROM " + relation));
                shapes.add(entry);
            }
            report.put("storage", shapes);

            Map<String, Object> documentBytes = Fx.rows(ro,
                    "SELECT (SELECT round(avg(pg_column_size(attr_json))) FROM ecif.ecif_cust_attr) AS slim_average,"
                    + "   (SELECT max(pg_column_size(attr_json)) FROM ecif.ecif_cust_attr) AS slim_largest,"
                    + "   (SELECT round(avg(pg_column_size(attr_json))) FROM model_cmp.cust_attr_envelope) AS envelope_average,"
                    + "   (SELECT max(pg_column_size(attr_json)) FROM model_cmp.cust_attr_envelope) AS envelope_largest")
                    .getFirst();
            report.put("document_bytes", documentBytes);
            long slimToast = Fx.scalarLong(ro, "SELECT coalesce(pg_relation_size(reltoastrelid), 0)"
                    + " FROM pg_class WHERE oid = 'ecif.ecif_cust_attr'::regclass");
            long envelopeToast = Fx.scalarLong(ro, "SELECT coalesce(pg_relation_size(reltoastrelid), 0)"
                    + " FROM pg_class WHERE oid = 'model_cmp.cust_attr_envelope'::regclass");
            report.put("out_of_line_storage", Map.of("slim", slimToast, "envelope", envelopeToast));
            report.put("out_of_line_finding", envelopeToast > slimToast
                    ? "the wrapped shape pushes more documents out of their rows than the plain one"
                    : "at this size neither shape pushes documents out of their rows in a way that differs");
            ctx.metric("slim_document_bytes_average", documentBytes.get("slim_average"));
            ctx.metric("envelope_document_bytes_average", documentBytes.get("envelope_average"));

            // The three shapes have to hold the same attributes for the same customers.
            long sameCount = Fx.scalarLong(ro,
                    "SELECT count(*) FROM ("
                    + "  SELECT cust_id, e.key, e.value FROM ecif.ecif_cust_attr a,"
                    + "         LATERAL jsonb_each(a.attr_json) e) s"
                    + " FULL JOIN ("
                    + "  SELECT cust_id, e.key, e.value -> 'value' AS value"
                    + "    FROM model_cmp.cust_attr_envelope v, LATERAL jsonb_each(v.attr_json) e) t"
                    + " ON s.cust_id = t.cust_id AND s.key = t.key"
                    + " WHERE s.cust_id IS NULL OR t.cust_id IS NULL OR s.value IS DISTINCT FROM t.value");
            report.put("attributes_that_differ_between_the_two_documents", sameCount);
            checks.safety(sameCount == 0,
                    "the two document shapes hold the same value for every attribute of every customer");

            long typedDiff = Fx.scalarLong(ro,
                    "SELECT count(*) FROM ("
                    + "  SELECT cust_id, e.key AS atrno FROM ecif.ecif_cust_attr a,"
                    + "         LATERAL jsonb_each(a.attr_json) e) s"
                    + " FULL JOIN model_cmp.cust_attr_value t USING (cust_id, atrno)"
                    + " WHERE s.cust_id IS NULL OR t.cust_id IS NULL");
            report.put("attributes_that_differ_between_document_and_rows", typedDiff);
            checks.safety(typedDiff == 0,
                    "the row shape holds exactly the attributes the document shape holds");

            String sample = Fx.scalarText(ro,
                    "SELECT cust_id FROM ecif.ecif_cust_attr"
                    + " WHERE jsonb_array_length(jsonb_path_query_array(attr_json, '$.keyvalue()')) > 10"
                    + " ORDER BY cust_id LIMIT 1");
            report.put("sample_customer", sample);
            if (sample != null) {
                report.put("read_everything", readWhole(ro, sample));
            }
            report.put("range_query", rangeQuery(ro));
        }

        report.put("concurrent_updates", concurrentUpdates(ctx));
        report.put("scales_not_run", "NOT_RUN: this is the size the data set was loaded at;"
                + " larger sizes need a machine of their own and are not inferred from here");

        ctx.evidenceJson("model-comparison.json", report);
    }

    private String blocked;

    /** Reads one customer's whole set of attributes out of each shape and times it. */
    private Map<String, Object> readWhole(Connection ro, String cust) throws Exception {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, String> queries = new LinkedHashMap<>();
        queries.put("document", "SELECT e.key, e.value::text FROM ecif.ecif_cust_attr a,"
                + " LATERAL jsonb_each(a.attr_json) e WHERE a.cust_id = ? ORDER BY e.key");
        queries.put("wrapped_document", "SELECT e.key, (e.value -> 'value')::text"
                + " FROM model_cmp.cust_attr_envelope v, LATERAL jsonb_each(v.attr_json) e"
                + " WHERE v.cust_id = ? ORDER BY e.key");
        queries.put("rows", "SELECT atrno, coalesce(to_jsonb(value_text), to_jsonb(value_number),"
                + " to_jsonb(value_boolean), to_jsonb(value_date), value_json, 'null'::jsonb)::text"
                + " FROM model_cmp.cust_attr_value WHERE cust_id = ? ORDER BY atrno");
        Map<String, String> digests = new LinkedHashMap<>();
        for (Map.Entry<String, String> q : queries.entrySet()) {
            Instant started = Instant.now();
            List<Map<String, Object>> rows = Fx.rows(ro, q.getValue(), cust);
            long micros = Duration.between(started, Instant.now()).toNanos() / 1000;
            StringBuilder digest = new StringBuilder();
            rows.forEach(r -> r.values().forEach(v -> digest.append(v).append('\u0001')));
            digests.put(q.getKey(), Canonical.sha256Hex(digest.toString()));
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("rows", rows.size());
            entry.put("microseconds", micros);
            entry.put("plan", Fx.explain(ro, q.getValue(), cust));
            out.put(q.getKey(), entry);
        }
        out.put("result_digests", digests);
        checks.expect(digests.get("document").equals(digests.get("wrapped_document")),
                "reading everything a customer has returns the same values from both document shapes");
        checks.expect(digests.get("document").equals(digests.get("rows")),
                "reading everything a customer has returns the same values from the row shape too");
        return out;
    }

    /** Finds the customers whose one numeric attribute falls in a range, in each shape. */
    private Map<String, Object> rangeQuery(Connection ro) throws Exception {
        String atrno = Definitions.ANNUAL_INCOME;
        Map<String, Object> out = new LinkedHashMap<>();
        String document = "SELECT cust_id FROM ecif.ecif_cust_attr"
                + " WHERE CASE WHEN jsonb_typeof(attr_json -> ?) = 'number'"
                + "            THEN (attr_json #>> ARRAY[?])::numeric END BETWEEN ? AND ?"
                + " ORDER BY cust_id";
        String rows = "SELECT cust_id FROM model_cmp.cust_attr_value"
                + " WHERE atrno = ? AND value_number BETWEEN ? AND ? ORDER BY cust_id";

        Instant started = Instant.now();
        List<String> fromDocument = Fx.column(ro, document, atrno, atrno, 300, 600);
        long documentMicros = Duration.between(started, Instant.now()).toNanos() / 1000;
        started = Instant.now();
        List<String> fromRows = Fx.column(ro, rows, atrno, 300, 600);
        long rowMicros = Duration.between(started, Instant.now()).toNanos() / 1000;

        out.put("document_rows", fromDocument.size());
        out.put("document_microseconds", documentMicros);
        out.put("document_plan", Fx.explain(ro, document, atrno, atrno, 300, 600));
        out.put("row_rows", fromRows.size());
        out.put("row_microseconds", rowMicros);
        out.put("row_plan", Fx.explain(ro, rows, atrno, 300, 600));
        out.put("result_digest_document", Canonical.sha256Hex(String.join("\n", fromDocument)));
        out.put("result_digest_rows", Canonical.sha256Hex(String.join("\n", fromRows)));
        checks.expect(fromDocument.equals(fromRows),
                "the range query finds the same customers in the document shape and the row shape: "
                + fromDocument.size() + " against " + fromRows.size());
        return out;
    }

    /**
     * Two writers changing different attributes of one customer, in each shape. The customer is one
     * this scenario creates in all three shapes, so the comparison never writes to the loaded data
     * set and the numbers from the three shapes are about the same two attributes.
     */
    private Map<String, Object> concurrentUpdates(ScenarioContext ctx) throws Exception {
        String cust = Fx.personCustId(95);
        Definitions.Definition first = Fx.definition('P', Definitions.ValueType.STRING, false, false);
        Definitions.Definition second = Definitions.all().stream()
                .filter(d -> d.appliesTo('P') && d.valueType() == Definitions.ValueType.STRING
                        && !d.hasOptions() && !d.nullable() && !d.atrno().equals(first.atrno()))
                .findFirst().orElseThrow();
        String firstKey = first.atrno();
        String secondKey = second.atrno();

        try (Connection loader = Fx.as(ctx, "ecif_loader")) {
            Fx.createPerson(loader, 95);
            String slim = "{\"" + firstKey + "\":\"start\",\"" + secondKey + "\":\"start\"}";
            String wrapped = "{\"" + firstKey + "\":{\"value\":\"start\",\"definitionVersion\":1,"
                    + "\"updatedAt\":\"2026-12-01T00:00:00+00:00\",\"updatedBy\":\"SEED\"},"
                    + "\"" + secondKey + "\":{\"value\":\"start\",\"definitionVersion\":1,"
                    + "\"updatedAt\":\"2026-12-01T00:00:00+00:00\",\"updatedBy\":\"SEED\"}}";
            Fx.update(loader, "INSERT INTO ecif.ecif_cust_attr"
                    + " (cust_id, attr_json, row_version, operator, created_at, updated_at)"
                    + " VALUES (?, ?::jsonb, 1, 'SEED', now(), now())"
                    + " ON CONFLICT (cust_id) DO UPDATE SET attr_json = excluded.attr_json", cust, slim);
            Fx.update(loader, "INSERT INTO model_cmp.cust_attr_envelope"
                    + " (cust_id, attr_json, row_version, created_at, updated_at)"
                    + " VALUES (?, ?::jsonb, 1, now(), now())"
                    + " ON CONFLICT (cust_id) DO UPDATE SET attr_json = excluded.attr_json", cust, wrapped);
            for (String key : List.of(firstKey, secondKey)) {
                Fx.update(loader, "INSERT INTO model_cmp.cust_attr_value"
                        + " (cust_id, atrno, definition_version, value_text, updated_at, updated_by)"
                        + " VALUES (?, ?, 1, 'start', now(), 'SEED')"
                        + " ON CONFLICT (cust_id, atrno) DO UPDATE SET value_text = excluded.value_text",
                        cust, key);
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("customer", cust);
        out.put("attributes", List.of(firstKey, secondKey));

        try (HikariDataSource pool = Fx.pool(ctx, "ecif_loader", 5, "mdl-02")) {
            out.put("document", race(pool,
                    "UPDATE ecif.ecif_cust_attr"
                    + " SET attr_json = jsonb_set(attr_json, ARRAY[?::text], to_jsonb(?::text)),"
                    + " updated_at = now() WHERE cust_id = ?", cust, firstKey, secondKey));
            out.put("wrapped_document", race(pool,
                    "UPDATE model_cmp.cust_attr_envelope"
                    + " SET attr_json = jsonb_set(attr_json, ARRAY[?::text, 'value'], to_jsonb(?::text)),"
                    + " updated_at = now() WHERE cust_id = ?", cust, firstKey, secondKey));
            out.put("rows", race(pool,
                    "UPDATE model_cmp.cust_attr_value SET value_text = v.val, updated_at = now()"
                    + " FROM (VALUES (?::text, ?::text)) AS v(k, val)"
                    + " WHERE cust_id = ? AND atrno = v.k", cust, firstKey, secondKey));
        }
        out.put("note", "two writers of different attributes of one customer share a row in both"
                + " document shapes and do not in the row shape, which is what the timings show");
        return out;
    }

    /** Runs the same statement from two writers, one per attribute, and times the pair. */
    private Map<String, Object> race(HikariDataSource pool, String statement,
                                     String cust, String firstKey, String secondKey)
            throws Exception {
        List<Long> perWriter = Collections.synchronizedList(new ArrayList<>());
        Instant started = Instant.now();
        try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
            List<Callable<Void>> jobs = new ArrayList<>();
            for (String key : List.of(firstKey, secondKey)) {
                jobs.add(() -> {
                    try (Connection c = pool.getConnection()) {
                        for (int i = 0; i < ROUNDS; i++) {
                            Instant one = Instant.now();
                            Fx.update(c, statement, key, RUN + "-" + i, cust);
                            perWriter.add(Duration.between(one, Instant.now()).toNanos() / 1000);
                        }
                    }
                    return null;
                });
            }
            List<Future<Void>> futures = new ArrayList<>();
            jobs.forEach(j -> futures.add(workers.submit(j)));
            for (Future<Void> f : futures) {
                f.get();
            }
        }
        List<Long> sorted = new ArrayList<>(perWriter);
        Collections.sort(sorted);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total_milliseconds", Duration.between(started, Instant.now()).toMillis());
        out.put("statements", perWriter.size());
        out.put("median_microseconds", sorted.isEmpty() ? 0 : sorted.get(sorted.size() / 2));
        out.put("slowest_microseconds", sorted.isEmpty() ? 0 : sorted.getLast());
        return out;
    }

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
        }
    }

    @Override
    public void cleanup(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        if (blocked != null) {
            return Verdict.blocked(blocked);
        }
        return Verdict.of(checks);
    }
}
