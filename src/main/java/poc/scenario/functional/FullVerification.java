package poc.scenario.functional;

import com.zaxxer.hikari.HikariDataSource;
import poc.datagen.DatasetSpec;
import poc.datagen.Manifest;
import poc.datagen.Datasets;
import poc.datagen.VerifyResult;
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
 * Everything that was loaded, counted and hashed again from what is stored.
 *
 * <p>Three different questions are asked and kept apart. A full comparison recomputes each table's
 * hash from every row it holds and matches it against the manifest written when the data was
 * produced. A set of structural checks looks for the things a hash would also catch but a reader
 * would rather see named: a key used twice, a child with no parent, a count that does not match the
 * shape the data set was defined with. A sample reads a handful of customers in detail; it is
 * reported separately because a sample proves nothing about the rows it did not read.
 *
 * <p>The time the full comparison takes is recorded for the size it ran at and for no other. How
 * long it would take at five times the size is a question for a machine that can hold five times
 * the data.
 */
public final class FullVerification implements Scenario {

    private final Checks checks = new Checks();
    private final Map<String, Object> report = new LinkedHashMap<>();

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        Manifest manifest = Fx.loadedDataset(ctx);
        DatasetSpec spec = Fx.specOf(manifest);
        report.put("dataset_id", manifest.datasetId());
        report.put("profile", manifest.profile());
        report.put("scale_customers", manifest.scaleCustomers());
        report.put("comparison_shapes_loaded", manifest.comparisonModels());

        Instant started = Instant.now();
        VerifyResult result;
        try (HikariDataSource pool = Fx.pool(ctx, "ecif_ro", 2, "dat-03")) {
            result = Datasets.verify(spec, Fx.datasetDir(ctx, manifest.datasetId()), pool);
        }
        long fullMs = Duration.between(started, Instant.now()).toMillis();
        report.put("full_comparison_ms", fullMs);
        report.put("full_comparison", result);
        ctx.metric("full_comparison_ms", fullMs);
        ctx.metric("tables_compared", result.tables().size());
        ctx.evidenceJson("table-verification.json", result);

        checks.safety(result.matched(),
                "every table holds the rows the manifest describes and hashes to the same value: "
                + String.join("; ", result.problems()));

        try (Connection ro = Fx.as(ctx, "ecif_ro")) {
            // Keys used twice, and children with no parent.
            List<Map<String, Object>> structure = new ArrayList<>();
            structure.add(count(ro, "customers with the same identifier twice",
                    "SELECT count(*) FROM (SELECT cust_id FROM poc.customer_registry"
                    + " GROUP BY 1 HAVING count(*) > 1) d"));
            structure.add(count(ro, "attribute documents with no customer",
                    "SELECT count(*) FROM ecif.ecif_cust_attr a"
                    + " LEFT JOIN poc.customer_registry r USING (cust_id) WHERE r.cust_id IS NULL"));
            structure.add(count(ro, "account attributions with no customer",
                    "SELECT count(*) FROM poc.account_owner o"
                    + " LEFT JOIN poc.customer_registry r USING (cust_id) WHERE r.cust_id IS NULL"));
            structure.add(count(ro, "account attributions with no account",
                    "SELECT count(*) FROM poc.account_owner o"
                    + " LEFT JOIN ecif.db_actpsn_dds p ON p.db_actpsn_actno = o.person_account_no"
                    + " LEFT JOIN ecif.db_actcmp_dds c ON c.db_actcmp_actno = o.company_account_no"
                    + " WHERE p.db_actpsn_actno IS NULL AND c.db_actcmp_actno IS NULL"));
            structure.add(count(ro, "trail entries for a customer that does not exist",
                    "SELECT count(*) FROM poc.customer_attr_audit a"
                    + " LEFT JOIN poc.customer_registry r USING (cust_id) WHERE r.cust_id IS NULL"));
            structure.add(count(ro, "notifications for a customer that does not exist",
                    "SELECT count(*) FROM poc.webhook_event e"
                    + " LEFT JOIN poc.customer_registry r USING (cust_id) WHERE r.cust_id IS NULL"));
            structure.add(count(ro, "definitions with no option document",
                    "SELECT count(*) FROM ecif.ecif_camr_meta m"
                    + " LEFT JOIN ecif.ecif_camr_json j USING (atrno) WHERE j.atrno IS NULL"));
            structure.add(count(ro, "documents whose root is not an object",
                    "SELECT count(*) FROM ecif.ecif_cust_attr WHERE jsonb_typeof(attr_json) <> 'object'"));
            structure.add(count(ro, "versions that disagree between the customer and the document",
                    "SELECT count(*) FROM poc.customer_registry r JOIN ecif.ecif_cust_attr a USING (cust_id)"
                    + " WHERE r.attr_version <> a.row_version"));
            report.put("structure", structure);
            for (Map<String, Object> s : structure) {
                checks.safety(((Number) s.get("found")).longValue() == 0,
                        "there are no " + s.get("check") + ": " + s.get("found"));
            }

            // The chain of versions the loader seeded, per customer.
            Map<String, Object> chain = Fx.rows(ro,
                    "SELECT count(*) AS seeded_entries,"
                    + "   count(*) FILTER (WHERE old_version = 0 AND new_version = 1) AS first_steps,"
                    + "   count(*) FILTER (WHERE old_version = 1 AND new_version = 2) AS second_steps,"
                    + "   count(DISTINCT cust_id) AS customers"
                    + "  FROM poc.customer_attr_audit WHERE origin = 'SEED'").getFirst();
            report.put("seeded_version_chain", chain);
            long customers = manifest.table("poc.customer_registry").rowCount();
            checks.expect(((Number) chain.get("seeded_entries")).longValue() == 2 * customers,
                    "the trail holds two seeded entries per customer: " + chain.get("seeded_entries")
                    + " for " + customers + " customers");
            checks.expect(((Number) chain.get("first_steps")).longValue() == customers
                            && ((Number) chain.get("second_steps")).longValue() == customers,
                    "each customer was taken from nothing to an empty document and then to its values");

            long events = manifest.table("poc.webhook_event").rowCount();
            report.put("notifications", events);
            report.put("notifications_per_customer", customers == 0 ? 0 : (double) events / customers);
            checks.expect(events > 0 && events <= customers,
                    "the simulated notifications are the fixture the manifest describes: " + events);

            // How the history is spread across the months it is partitioned by.
            List<Map<String, Object>> months = Fx.rows(ro,
                    "SELECT c.relname AS partition,"
                    + "   (SELECT count(*) FROM poc.customer_attr_audit a WHERE a.tableoid = c.oid) AS rows"
                    + "  FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid"
                    + " WHERE i.inhparent = 'poc.customer_attr_audit'::regclass"
                    + " ORDER BY 1");
            report.put("trail_rows_per_month", months);
            long inPartitions = months.stream().mapToLong(m -> ((Number) m.get("rows")).longValue()).sum();
            long inTable = Fx.scalarLong(ro, "SELECT count(*) FROM poc.customer_attr_audit");
            checks.safety(inPartitions == inTable,
                    "every trail entry is in one of the months: " + inPartitions + " of " + inTable);

            // A sample, reported on its own because it speaks only for what it read.
            List<Map<String, Object>> sample = Fx.rows(ro,
                    "SELECT a.cust_id, r.cust_kind, a.row_version,"
                    + "   jsonb_array_length(jsonb_path_query_array(a.attr_json, '$.keyvalue()')) AS attributes,"
                    + "   pg_column_size(a.attr_json) AS stored_bytes,"
                    + "   (SELECT count(*) FROM poc.account_owner o WHERE o.cust_id = a.cust_id) AS accounts"
                    + "  FROM ecif.ecif_cust_attr a JOIN poc.customer_registry r USING (cust_id)"
                    + " ORDER BY a.cust_id LIMIT 20");
            report.put("sample", sample);
            report.put("sample_note", "a sample says nothing about the rows it did not read;"
                    + " the full comparison above is what covers them");
            ctx.evidenceJson("sample.json", sample);
        }

        report.put("larger_sizes", "NOT_RUN: the time above is for this size on this machine."
                + " Whether a comparison of five times the data is practical has to be measured"
                + " where five times the data fits");
        ctx.evidenceJson("verification-report.json", report);
    }

    private static Map<String, Object> count(Connection ro, String what, String sql) throws Exception {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("check", what);
        out.put("found", Fx.scalarLong(ro, sql));
        return out;
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
