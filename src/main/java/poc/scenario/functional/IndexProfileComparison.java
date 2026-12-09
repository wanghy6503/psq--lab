package poc.scenario.functional;

import poc.datagen.Canonical;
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

/**
 * The same questions asked of the same data under two index arrangements: the primary key alone,
 * and the general document index on top of it.
 *
 * <p>Both have to answer identically. What differs is the cost, and the cost that matters most is
 * not the size of the index but what it does to writes: with any index on the document, a change to
 * the document can no longer be made in place, so every change rewrites index entries as well. That
 * is counted here.
 *
 * <p>Both arrangements are measured on the same database one after the other rather than on two
 * copies of it, so the numbers are a comparison between the two and not a capacity result.
 */
public final class IndexProfileComparison implements Scenario {

    private static final String ACTOR = "SCN-IDX01";
    private static final String RUN = "scenario-idx-01";
    private static final int WRITES = 15;

    private final Checks checks = new Checks();
    private final List<Map<String, Object>> profiles = new ArrayList<>();
    private final Map<String, Object> notes = new LinkedHashMap<>();

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
            Fx.createPerson(c, 60);
        }
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        notes.put("isolation", "both arrangements are measured on the same database in turn;"
                + " the numbers compare the two and are not a capacity statement");
        String cust = Fx.personCustId(60);

        String atrno;
        String value;
        try (Connection ro = Fx.as(ctx, "ecif_ro")) {
            Map<String, Object> busiest = Fx.rows(ro,
                    "SELECT e.key AS atrno, e.value::text AS value, count(*) AS holders"
                    + "  FROM ecif.ecif_cust_attr a, LATERAL jsonb_each(a.attr_json) AS e"
                    + " WHERE jsonb_typeof(e.value) = 'string'"
                    + " GROUP BY 1, 2 ORDER BY 3 DESC, 1, 2 LIMIT 1").getFirst();
            atrno = (String) busiest.get("atrno");
            value = (String) busiest.get("value");
            notes.put("predicate", Map.of("atrno", atrno, "value", value,
                    "holders", busiest.get("holders")));
        }

        // The predicate comes from what the data holds, which is an attribute with a short list
        // of legal values; the writes need one that takes free text, so they use their own.
        poc.datagen.Definitions.Definition writable =
                Fx.definition('P', poc.datagen.Definitions.ValueType.STRING, false, false);
        notes.put("attribute_written_during_the_measurement", writable.atrno());
        try (Connection app = Fx.as(ctx, "ecif_app")) {
            Api.upsert(app, Fx.uuidV7(), "seed", cust, 0L,
                    "{\"" + atrno + "\":" + value + ",\"" + writable.atrno() + "\":\"start\"}",
                    ACTOR, Instant.now(), RUN);
        }

        profiles.add(measure(ctx, "index-j0.sql", "the primary key alone", atrno, value, cust, writable.atrno()));
        profiles.add(measure(ctx, "index-j1.sql", "the general document index", atrno, value, cust, writable.atrno()));

        Map<String, Object> baseline = profiles.get(0);
        Map<String, Object> indexed = profiles.get(1);

        checks.expect(baseline.get("containment_hash").equals(indexed.get("containment_hash"))
                        && baseline.get("containment_rows").equals(indexed.get("containment_rows")),
                "both arrangements answer the containment question identically");
        checks.expect(baseline.get("existence_hash").equals(indexed.get("existence_hash")),
                "both arrangements answer the key-existence question identically");

        long baseInPlace = ((Number) baseline.get("updates_in_place")).longValue();
        long indexedInPlace = ((Number) indexed.get("updates_in_place")).longValue();
        checks.expect(baseInPlace > 0,
                "without a document index a change to the document can be made in place: "
                + baseInPlace + " of " + WRITES);
        checks.expect(indexedInPlace == 0,
                "with a document index no change to the document can be made in place: "
                + indexedInPlace + " of " + WRITES);
        notes.put("in_place_updates_lost_to_the_index", baseInPlace - indexedInPlace);
        notes.put("write_ahead_log_bytes_added_by_the_index",
                ((Number) indexed.get("wal_bytes")).longValue() - ((Number) baseline.get("wal_bytes")).longValue());
        notes.put("index_bytes", indexed.get("index_bytes"));
        ctx.metric("in_place_updates_without_index", baseInPlace);
        ctx.metric("in_place_updates_with_index", indexedInPlace);
        ctx.metric("document_index_bytes", indexed.get("index_bytes"));

        boolean indexUsed = Boolean.TRUE.equals(indexed.get("containment_used_the_index"));
        notes.put("containment_used_the_index", indexUsed);
        notes.put("plan_note", indexUsed
                ? "the planner chose the document index for the containment query"
                : "the planner preferred a scan at this size; the plan is recorded rather than forced");

        ctx.evidenceJson("index-profiles.json", profiles);
        ctx.evidenceJson("index-comparison.json", notes);
    }

    private Map<String, Object> measure(ScenarioContext ctx, String profile, String label,
                                        String atrno, String value, String cust, String writable)
            throws Exception {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("profile", profile);
        out.put("arrangement", label);

        try (Connection su = Fx.as(ctx, "postgres")) {
            Fx.runSqlFile(su, Fx.profile(ctx, profile));
            Fx.exec(su, "ANALYZE ecif.ecif_cust_attr");
        }

        String containment = "SELECT cust_id FROM ecif.ecif_cust_attr"
                + " WHERE attr_json @> ?::jsonb ORDER BY cust_id";
        String existence = "SELECT cust_id FROM ecif.ecif_cust_attr"
                + " WHERE jsonb_exists(attr_json, ?) ORDER BY cust_id";
        String document = "{\"" + atrno + "\":" + value + "}";

        try (Connection ro = Fx.as(ctx, "ecif_ro"); Connection monitor = Fx.as(ctx, "ecif_monitor")) {
            Instant started = Instant.now();
            List<String> hits = Fx.column(ro, containment, document);
            out.put("containment_ms", Duration.between(started, Instant.now()).toMillis());
            out.put("containment_rows", hits.size());
            out.put("containment_hash", Canonical.sha256Hex(String.join("\n", hits)));
            Object plan = Fx.explain(ro, containment, document);
            out.put("containment_plan", plan);
            out.put("containment_used_the_index", Fx.planMentions(plan, "cust_attr_document_idx"));

            started = Instant.now();
            List<String> present = Fx.column(ro, existence, atrno);
            out.put("existence_ms", Duration.between(started, Instant.now()).toMillis());
            out.put("existence_rows", present.size());
            out.put("existence_hash", Canonical.sha256Hex(String.join("\n", present)));
            out.put("existence_plan", Fx.explain(ro, existence, atrno));

            out.put("index_bytes", Fx.scalarLong(monitor,
                    "SELECT coalesce(sum(pg_relation_size(indexrelid)), 0) FROM pg_index"
                    + " WHERE indrelid = 'ecif.ecif_cust_attr'::regclass"
                    + "   AND indexrelid <> 'ecif.ecif_cust_attr_pkey'::regclass"));
            out.put("table_bytes", Fx.bytes(monitor, "ecif.ecif_cust_attr"));

            Fx.settleStats(monitor);
            Map<String, Long> before = Fx.tupleStats(monitor, "ecif.ecif_cust_attr");
            long walBefore = Fx.walBytes(monitor);
            Instant writeStart = Instant.now();
            try (Connection app = Fx.as(ctx, "ecif_app")) {
                for (int i = 0; i < WRITES; i++) {
                    long version = Fx.scalarLong(ro,
                            "SELECT attr_version FROM poc.customer_registry WHERE cust_id = ?", cust);
                    String change = "{\"" + writable + "\":\"round-" + profile.charAt(7) + i + "\"}";
                    Api.patch(app, Fx.uuidV7(), Fx.intentHash("PATCH", cust, change, ACTOR),
                            cust, version, change, ACTOR, Instant.now(), RUN);
                }
            }
            out.put("write_ms", Duration.between(writeStart, Instant.now()).toMillis());
            out.put("wal_bytes", Fx.walBytes(monitor) - walBefore);
            Fx.settleStats(monitor);
            Map<String, Long> after = Fx.tupleStats(monitor, "ecif.ecif_cust_attr");
            out.put("updates", after.get("n_tup_upd") - before.get("n_tup_upd"));
            out.put("updates_in_place", after.get("n_tup_hot_upd") - before.get("n_tup_hot_upd"));
        }
        return out;
    }

    @Override
    public void cleanup(ScenarioContext ctx) throws Exception {
        try (Connection su = Fx.as(ctx, "postgres")) {
            Fx.runSqlFile(su, Fx.profile(ctx, "index-j4.sql"));
            Fx.exec(su, "ANALYZE ecif.ecif_cust_attr");
        }
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
