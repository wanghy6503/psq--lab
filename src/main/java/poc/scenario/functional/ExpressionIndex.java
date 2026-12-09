package poc.scenario.functional;

import poc.datagen.Definitions;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * An index over an expression only answers queries that spell the expression the same way, and the
 * expression has to be safe for every document in the table, not only the well formed ones.
 *
 * <p>The fixtures here are the awkward ones: a customer whose document never set the attribute, one
 * who recorded its value as unknown, and one whose value is text where a number was expected. The
 * last of those is written past the interface on purpose, because the interface would have refused
 * it; a real import can still produce it.
 *
 * <p>A conversion written without a type test would fail on that row, and it would fail whether it
 * sat in the index or in the query, because the order in which conditions are evaluated is not
 * something a query can rely on. The guarded conversion returns nothing for it instead, which is
 * what lets both the index and the query survive the row.
 */
public final class ExpressionIndex implements Scenario {

    private static final String ACTOR = "SCN-IDX03";
    private static final String RUN = "scenario-idx-03";
    private static final String NUMBER = Definitions.ANNUAL_INCOME;

    private static final String GUARDED =
            "CASE WHEN jsonb_typeof(attr_json -> '" + NUMBER + "') = 'number'"
            + " THEN (attr_json #>> '{" + NUMBER + "}')::numeric END";
    private static final String NAIVE = "(attr_json #>> '{" + NUMBER + "}')::numeric";

    private final Checks checks = new Checks();
    private final Map<String, Object> report = new LinkedHashMap<>();

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
            for (int i = 70; i <= 73; i++) {
                Fx.createPerson(c, i);
            }
        }
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        Map<String, String> fixtures = new LinkedHashMap<>();
        fixtures.put(Fx.personCustId(70), "{\"" + NUMBER + "\": 100.00}");
        fixtures.put(Fx.personCustId(71), "{\"" + NUMBER + "\": 900.00}");
        fixtures.put(Fx.personCustId(72), "{}");
        fixtures.put(Fx.personCustId(73), "{\"" + NUMBER + "\": \"not a number\"}");
        report.put("fixtures", fixtures);

        // Written past the interface: the interface validates the value against its definition and
        // would refuse the last one, but an import that does not go through it can still land it.
        try (Connection loader = Fx.as(ctx, "ecif_loader")) {
            for (Map.Entry<String, String> f : fixtures.entrySet()) {
                Fx.update(loader, "INSERT INTO ecif.ecif_cust_attr"
                        + " (cust_id, attr_json, row_version, operator, created_at, updated_at)"
                        + " VALUES (?, ?::jsonb, 1, ?, now(), now())"
                        + " ON CONFLICT (cust_id) DO UPDATE SET attr_json = excluded.attr_json",
                        f.getKey(), f.getValue(), ACTOR);
            }
        }

        // The index is built after the awkward rows exist, so building it is itself a test.
        try (Connection su = Fx.as(ctx, "postgres")) {
            String built = Fx.attempt(() -> {
                Fx.runSqlFile(su, Fx.profile(ctx, "index-j3.sql"));
                Fx.exec(su, "ANALYZE ecif.ecif_cust_attr");
            });
            report.put("index_built_over_the_awkward_rows", built);
            checks.expect("OK".equals(built),
                    "the guarded conversion lets the index be built over every document: " + built);
            report.put("index_definition", Fx.scalarText(su,
                    "SELECT indexdef FROM pg_indexes WHERE indexname = 'cust_attr_income_value_idx'"));
            report.put("index_definition_hash", poc.datagen.Canonical.sha256Hex(
                    String.valueOf(report.get("index_definition"))));
        }

        try (Connection ro = Fx.as(ctx, "ecif_ro")) {
            // The same expression the index was built from, used as a range filter.
            String range = "SELECT cust_id, " + GUARDED + " AS value FROM ecif.ecif_cust_attr"
                    + " WHERE " + GUARDED + " BETWEEN ? AND ? ORDER BY " + GUARDED + ", cust_id";
            List<Map<String, Object>> inRange = Fx.rows(ro, range, 50, 1000);
            report.put("range_rows", inRange);
            List<String> ids = inRange.stream().map(r -> String.valueOf(r.get("cust_id"))).toList();
            checks.expect(ids.contains(Fx.personCustId(70)) && ids.contains(Fx.personCustId(71)),
                    "the range query finds the customers whose value is a number inside it");
            checks.expect(!ids.contains(Fx.personCustId(72)) && !ids.contains(Fx.personCustId(73)),
                    "the range query returns neither the customer without the attribute nor the one"
                    + " whose value is not a number");

            Object plan = Fx.explain(ro, range, 50, 1000);
            report.put("range_plan", plan);
            report.put("range_used_the_index", Fx.planMentions(plan, "cust_attr_income_value_idx"));

            // Ordering and paging, spelled the same way.
            String page = "SELECT cust_id, " + GUARDED + " AS value FROM ecif.ecif_cust_attr"
                    + " WHERE " + GUARDED + " IS NOT NULL AND (" + GUARDED + ", cust_id) > (?, ?)"
                    + " ORDER BY " + GUARDED + ", cust_id LIMIT 2";
            List<Map<String, Object>> firstPage = Fx.rows(ro, page, 0, "");
            List<Map<String, Object>> secondPage = firstPage.isEmpty() ? List.of()
                    : Fx.rows(ro, page, firstPage.getLast().get("value"), firstPage.getLast().get("cust_id"));
            report.put("first_page", firstPage);
            report.put("second_page", secondPage);
            checks.expect(firstPage.size() <= 2 && secondPage.stream().noneMatch(firstPage::contains),
                    "paging by the indexed expression returns each row once");
            report.put("page_plan", Fx.explain(ro, page, 0, ""));

            // The same conversion without the type test, over the same rows.
            String naive = Fx.attempt(() -> Fx.rows(ro,
                    "SELECT cust_id FROM ecif.ecif_cust_attr WHERE " + NAIVE + " > 0"));
            report.put("conversion_without_a_type_test", naive);
            checks.expect(!"OK".equals(naive),
                    "a conversion without a type test fails on the row whose value is text: " + naive);

            // Ordering the conditions differently does not make it safe.
            String reordered = Fx.attempt(() -> Fx.rows(ro,
                    "SELECT cust_id FROM ecif.ecif_cust_attr"
                    + " WHERE jsonb_typeof(attr_json -> '" + NUMBER + "') = 'number' AND " + NAIVE + " > 0"));
            report.put("conversion_guarded_only_by_condition_order", reordered);
            report.put("order_note", "a condition written before the conversion is not a guarantee that"
                    + " it runs first; only a conversion that is safe for every row is safe");

            // Values come back typed, and match what was written.
            List<Map<String, Object>> typed = Fx.rows(ro,
                    "SELECT cust_id, " + GUARDED + " AS value, pg_typeof(" + GUARDED + ")::text AS type"
                    + " FROM ecif.ecif_cust_attr WHERE cust_id LIKE 'P:T9%' ORDER BY cust_id");
            report.put("typed_results", typed);
            boolean numericType = typed.stream().allMatch(r -> "numeric".equals(r.get("type")));
            checks.expect(numericType, "the conversion yields a number for every row it is applied to");
            Map<String, Object> hundred = typed.stream()
                    .filter(r -> Fx.personCustId(70).equals(r.get("cust_id"))).findFirst().orElseThrow();
            checks.expect(String.valueOf(hundred.get("value")).startsWith("100"),
                    "the converted value is the one the document holds: " + hundred.get("value"));
        }

        ctx.evidenceJson("expression-index.json", report);
        ctx.metric("range_used_the_index", report.get("range_used_the_index"));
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
