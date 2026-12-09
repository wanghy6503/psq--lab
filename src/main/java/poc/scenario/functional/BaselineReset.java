package poc.scenario.functional;

import com.zaxxer.hikari.HikariDataSource;
import poc.datagen.DatasetSpec;
import poc.datagen.Datasets;
import poc.datagen.Manifest;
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
 * Two ways of starting a measurement, and the rule that their results are never put side by side.
 *
 * <p>Returning to the baseline rebuilds the data from the files it was produced from, so the next
 * measurement starts from the state the one before it started from; doing it twice has to land on
 * the same hashes both times. Carrying on without returning keeps whatever the last measurement
 * did, which is what a long-running test needs and what makes its numbers incomparable with the
 * first kind.
 *
 * <p>The data is rebuilt from the pieces on disk rather than generated again, so what is being
 * checked is that the rebuild lands exactly where the load did.
 */
public final class BaselineReset implements Scenario {

    private static final String ACTOR = "SCN-DAT08";
    private static final String RUN = "scenario-dat-08";

    /** Everything a rebuild empties, in an order that respects what points at what. */
    private static final List<String> EMPTY_IN_ORDER = List.of(
            "poc.webhook_event", "poc.webhook_filter", "poc.webhook_registry",
            "poc.operation_receipt", "poc.customer_attr_audit",
            "model_cmp.cust_attr_value", "model_cmp.cust_attr_envelope",
            "ecif.ecif_cust_attr", "poc.account_owner", "poc.customer_registry",
            "ecif.db_actpsn_dds", "ecif.db_actcmp_dds", "ecif.db_cifpsn_dds", "ecif.db_cifcmp_dds",
            "poc.index_build_log", "poc.index_registry", "poc.attribute_definition_audit",
            "poc.attribute_definition_history", "ecif.ecif_camr_json", "ecif.ecif_camr_meta");

    private final Checks checks = new Checks();
    private final Map<String, Object> report = new LinkedHashMap<>();
    private final List<Map<String, Object>> audit = new ArrayList<>();
    private Manifest manifest;
    private DatasetSpec spec;

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
        }
        manifest = Fx.loadedDataset(ctx);
        spec = Fx.specOf(manifest);
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        report.put("dataset_id", manifest.datasetId());
        Map<String, String> baseline = hashes(ctx);
        report.put("baseline_hashes", baseline);
        Map<String, Object> baselineIndexes = indexes(ctx);
        report.put("baseline_indexes", baselineIndexes);

        // Something changes.
        String changed = mutate(ctx, "first");
        Map<String, String> afterChange = hashes(ctx);
        report.put("hashes_after_the_change", afterChange);
        checks.expect(!baseline.equals(afterChange),
                "the change really did move the data away from the baseline");

        // Back to the baseline, twice, landing in the same place both times.
        for (int round = 1; round <= 2; round++) {
            Instant started = Instant.now();
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("round", round);
            entry.put("mode", "baseline");
            entry.put("started", started.toString());
            long rows = rebuild(ctx);
            entry.put("rows_restored", rows);
            entry.put("took_ms", Duration.between(started, Instant.now()).toMillis());
            Map<String, String> restored = hashes(ctx);
            entry.put("matches_baseline", baseline.equals(restored));
            audit.add(entry);
            checks.safety(baseline.equals(restored),
                    "returning to the baseline in round " + round + " restores every hash");
            if (round == 1) {
                mutate(ctx, "second");
            }
        }
        Map<String, Object> restoredIndexes = indexes(ctx);
        report.put("indexes_after_the_rebuild", restoredIndexes);
        checks.expect(baselineIndexes.keySet().equals(restoredIndexes.keySet()),
                "the rebuild leaves the same indexes in place");

        // Carrying on without returning: the change stays and can be followed.
        String kept = mutate(ctx, "kept");
        Map<String, String> continuous = hashes(ctx);
        report.put("hashes_in_continuous_mode", continuous);
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("mode", "none");
        entry.put("customer", kept);
        entry.put("matches_baseline", baseline.equals(continuous));
        audit.add(entry);
        checks.expect(!baseline.equals(continuous),
                "carrying on without returning keeps the change");

        try (Connection ro = Fx.as(ctx, "ecif_ro")) {
            List<Map<String, Object>> trail = Fx.rows(ro,
                    "SELECT cust_id, old_version, new_version, origin, request_id::text AS request,"
                    + "   patch ->> 'operation' AS operation"
                    + "  FROM poc.customer_attr_audit WHERE cust_id = ? AND origin = 'CLIENT'"
                    + " ORDER BY new_version", kept);
            report.put("change_kept_in_continuous_mode", trail);
            checks.expect(!trail.isEmpty(),
                    "the change made in continuous mode can be followed in the trail");
        }

        report.put("comparing_the_two",
                "numbers from a run that returned to the baseline and one that did not are about"
                + " different starting states and are never put side by side");

        // Back to the baseline so the next scenario starts where this one found things.
        rebuild(ctx);
        Map<String, String> finalHashes = hashes(ctx);
        report.put("hashes_at_the_end", finalHashes);
        checks.safety(baseline.equals(finalHashes),
                "the data set is back at its baseline when the scenario finishes");

        ctx.evidenceJson("reset-audit.json", audit);
        ctx.evidenceJson("reset-report.json", report);
        ctx.metric("reset_rounds", audit.size());
    }

    /** Hash of every table the data set fills, computed from what is stored. */
    private Map<String, String> hashes(ScenarioContext ctx) throws Exception {
        Map<String, String> out = new LinkedHashMap<>();
        try (Connection ro = Fx.as(ctx, "ecif_ro")) {
            for (Manifest.TableManifest t : manifest.tables()) {
                out.put(t.table(), Fx.scalarText(ro,
                        "SELECT poc.table_root_hash(?::regclass)", t.table()));
            }
        }
        return out;
    }

    private Map<String, Object> indexes(ScenarioContext ctx) throws Exception {
        Map<String, Object> out = new LinkedHashMap<>();
        try (Connection ro = Fx.as(ctx, "ecif_ro")) {
            for (Map<String, Object> row : Fx.rows(ro,
                    "SELECT schemaname || '.' || indexname AS name, indexdef AS definition"
                    + "  FROM pg_indexes WHERE schemaname IN ('ecif', 'poc', 'model_cmp') ORDER BY 1")) {
                out.put((String) row.get("name"), row.get("definition"));
            }
        }
        return out;
    }

    /** Empties the tables the data set fills and loads them again from the pieces on disk. */
    private long rebuild(ScenarioContext ctx) throws Exception {
        try (Connection su = Fx.as(ctx, "postgres")) {
            Fx.update(su, "DELETE FROM poc.load_chunk WHERE dataset_id = ?", manifest.datasetId());
            Fx.update(su, "DELETE FROM poc.dataset_state WHERE dataset_id = ?", manifest.datasetId());
            Fx.exec(su, "TRUNCATE " + String.join(", ", EMPTY_IN_ORDER));
        }
        try (HikariDataSource pool = Fx.pool(ctx, "ecif_loader", 5, "dat-08")) {
            Datasets.LoadResult result = Datasets.load(spec, Fx.datasetDir(ctx, manifest.datasetId()), pool, 4);
            return result.rowsCopied();
        }
    }

    /** Makes one real change through the controlled interface, to a customer of the data set. */
    private String mutate(ScenarioContext ctx, String label) throws Exception {
        try (Connection app = Fx.as(ctx, "ecif_app"); Connection ro = Fx.as(ctx, "ecif_ro")) {
            Map<String, Object> pick = Fx.rows(ro,
                    "SELECT a.cust_id, e.key AS atrno FROM ecif.ecif_cust_attr a,"
                    + "   LATERAL jsonb_each(a.attr_json) e"
                    + " WHERE jsonb_typeof(e.value) = 'string' AND a.cust_id NOT LIKE '%:T9%'"
                    + " ORDER BY a.cust_id LIMIT 1").getFirst();
            String cust = (String) pick.get("cust_id");
            String atrno = (String) pick.get("atrno");
            long version = Fx.scalarLong(ro,
                    "SELECT attr_version FROM poc.customer_registry WHERE cust_id = ?", cust);
            String change = "{\"" + atrno + "\":\"" + label + "\"}";
            String outcome = Fx.attempt(() -> Api.patch(app, Fx.uuidV7(),
                    Fx.intentHash("PATCH", cust, change, ACTOR), cust, version, change, ACTOR,
                    Instant.now(), RUN));
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("mutation", label);
            entry.put("customer", cust);
            entry.put("attribute", atrno);
            entry.put("outcome", outcome);
            audit.add(entry);
            return cust;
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
        return Verdict.of(checks);
    }
}
