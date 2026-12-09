package poc.scenario.functional;

import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every source column has to arrive somewhere. The mapping catalogue claims a landing column and,
 * unless the column is deliberately left behind, a target column for each of them; this compares
 * both claims against what the database actually holds, column by column.
 *
 * <p>It also checks the two things the target model is supposed to have changed: the landing layer
 * still carries the wide decimal form of every source number, and the target layer carries none of
 * them, having replaced each with a native integer guarded by a range constraint.
 */
public final class SchemaCoverage implements Scenario {

    private final Checks checks = new Checks();
    private final Map<String, Object> report = new LinkedHashMap<>();

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        Path catalogue = ctx.home().project("catalog/schema-mapping.csv");
        List<Map<String, String>> mapping = Fx.readCsv(catalogue);
        report.put("mapping_file", catalogue.toString());
        report.put("mapping_sha256", Fx.sha256File(catalogue));
        report.put("source_sql_sha256", sourceHash(ctx));
        report.put("source_columns", mapping.size());

        checks.expect(mapping.size() == 359, "the catalogue describes all 359 source columns");

        try (Connection c = Fx.as(ctx, "ecif_ro")) {
            Map<String, String> actual = columnTypes(c);
            Set<String> primaryKeys = primaryKeyColumns(c);

            List<Map<String, Object>> unresolved = new ArrayList<>();
            List<Map<String, Object>> typeMismatch = new ArrayList<>();
            List<Map<String, Object>> missingCheck = new ArrayList<>();
            Set<String> decisions = new LinkedHashSet<>();
            int compatOnly = 0;
            int derived = 0;
            int sourcePk = 0;
            int nativeConversions = 0;

            for (Map<String, String> row : mapping) {
                String landing = "compat." + row.get("source_table").toLowerCase()
                        + "." + row.get("source_column").toLowerCase();
                decisions.add(row.get("mapping_decision"));
                verifyColumn(actual, landing, row.get("proposed_compat_pg_type"), unresolved, typeMismatch);

                if ("compat_only".equals(row.get("mapping_decision"))) {
                    compatOnly++;
                } else {
                    String target = row.get("ecif_target_table") + "." + row.get("ecif_target_column");
                    verifyColumn(actual, target, row.get("ecif_pg_type"), unresolved, typeMismatch);
                    if ("derive".equals(row.get("mapping_decision"))) {
                        derived++;
                    }
                    if (!row.get("check_constraint").isBlank()) {
                        nativeConversions++;
                        if (!hasCheckOn(c, row.get("ecif_target_table"), row.get("ecif_target_column"))) {
                            missingCheck.add(Map.of("column", target,
                                    "declared", row.get("check_constraint")));
                        }
                    }
                }

                if ("true".equals(row.get("primary_key"))) {
                    sourcePk++;
                    if (!primaryKeys.contains(landing)) {
                        unresolved.add(Map.of("column", landing, "problem", "declared a source key but is not one here"));
                    }
                }
            }

            report.put("decisions", decisions);
            report.put("compat_only_columns", compatOnly);
            report.put("identity_only_columns", derived);
            report.put("source_primary_key_columns", sourcePk);
            report.put("native_conversions_with_range_check", nativeConversions);
            report.put("unresolved", unresolved);
            report.put("type_mismatch", typeMismatch);
            report.put("missing_range_check", missingCheck);

            checks.expect(unresolved.isEmpty(), "every source column resolves to a column that exists: "
                    + unresolved.size() + " unresolved");
            long zoneOnly = typeMismatch.stream()
                    .filter(m -> "timestamp without time zone".equals(m.get("declared"))
                            && "timestamp with time zone".equals(m.get("actual")))
                    .count();
            if (zoneOnly > 0) {
                Map<String, Object> defect = new LinkedHashMap<>();
                defect.put("columns", typeMismatch.stream()
                        .filter(m -> "timestamp without time zone".equals(m.get("declared")))
                        .map(m -> m.get("column")).toList());
                defect.put("stored_as", "timestamp with time zone");
                defect.put("catalogue_says", "timestamp without time zone");
                defect.put("where_the_defect_is", "the schema, not the database: an operational"
                        + " timestamp is stored with its zone and the catalogue records that for"
                        + " five such columns and not for these; the cells for these have to say"
                        + " timestamptz and convert, as the five already do");
                ctx.evidenceJson("catalogue-defect.json", defect);
                report.put("catalogue_defect", defect);
            }
            checks.expect(typeMismatch.isEmpty(), "every column has the declared type: "
                    + typeMismatch.size() + " differ"
                    + (zoneOnly == typeMismatch.size() && zoneOnly > 0
                       ? ", all of them an operational timestamp the catalogue still describes without"
                         + " its zone while the database stores it with one"
                       : ""));
            checks.expect(missingCheck.isEmpty(), "every converted number carries a range constraint: "
                    + missingCheck.size() + " without one");
            checks.expect(sourcePk == 12, "the 12 source key columns are recorded and are keys here");
            checks.expect(derived == 2, "the 2 columns that gained a key of their own are recorded");
            checks.expect(compatOnly == 4, "the columns the target leaves behind are recorded: " + compatOnly);

            // The point of the target layer: the wide decimal form stays in the landing copy and
            // does not survive into the tables the workload reads.
            List<Map<String, Object>> landingDecimals = Fx.rows(c, DECIMAL_COLUMNS, "compat");
            List<Map<String, Object>> targetDecimals = Fx.rows(c, DECIMAL_COLUMNS, "ecif");
            report.put("landing_decimal_columns", landingDecimals.size());
            report.put("target_decimal_columns", targetDecimals);
            checks.expect(landingDecimals.size() > 100,
                    "the landing layer keeps the wide decimal form: " + landingDecimals.size() + " columns");
            checks.expect(targetDecimals.isEmpty(),
                    "the target layer has no wide decimal columns left: " + targetDecimals.size());

            List<Map<String, Object>> nativeTypes = Fx.rows(c,
                    "SELECT format_type(a.atttypid, a.atttypmod) AS type, count(*) AS columns"
                    + "   FROM pg_attribute a JOIN pg_class t ON t.oid = a.attrelid"
                    + "   JOIN pg_namespace n ON n.oid = t.relnamespace"
                    + "  WHERE n.nspname = 'ecif' AND t.relname LIKE 'db\\_%' AND a.attnum > 0"
                    + "    AND NOT a.attisdropped GROUP BY 1 ORDER BY 1");
            report.put("target_base_table_types", nativeTypes);
        }

        ctx.evidenceJson("schema-coverage.json", report);
        ctx.metric("source_columns", mapping.size());
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }

    private static final String DECIMAL_COLUMNS =
            "SELECT n.nspname || '.' || t.relname || '.' || a.attname AS column,"
            + "       format_type(a.atttypid, a.atttypmod) AS type"
            + "  FROM pg_attribute a JOIN pg_class t ON t.oid = a.attrelid"
            + "  JOIN pg_namespace n ON n.oid = t.relnamespace"
            + " WHERE n.nspname = ? AND t.relkind = 'r' AND a.attnum > 0 AND NOT a.attisdropped"
            + "   AND format_type(a.atttypid, a.atttypmod) LIKE 'numeric(%'"
            + " ORDER BY 1";

    private void verifyColumn(Map<String, String> actual, String column, String declared,
                              List<Map<String, Object>> unresolved, List<Map<String, Object>> mismatch) {
        String found = actual.get(column);
        if (found == null) {
            unresolved.add(Map.of("column", column, "problem", "declared by the catalogue but absent"));
            return;
        }
        String want = normalise(declared);
        if (!found.equals(want)) {
            mismatch.add(Map.of("column", column, "declared", want, "actual", found));
        }
    }

    /** The catalogue writes types the way a person would; the catalog writes them its own way. */
    private static String normalise(String declared) {
        String d = declared.strip();
        if (d.startsWith("varchar(")) {
            return "character varying(" + d.substring(8);
        }
        if (d.startsWith("bigint GENERATED")) {
            return "bigint";
        }
        if (d.equals("timestamptz")) {
            return "timestamp with time zone";
        }
        return d;
    }

    private static Map<String, String> columnTypes(Connection c) throws SQLException {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map<String, Object> row : Fx.rows(c,
                "SELECT n.nspname || '.' || t.relname || '.' || a.attname AS column,"
                + "       format_type(a.atttypid, a.atttypmod) AS type"
                + "  FROM pg_attribute a JOIN pg_class t ON t.oid = a.attrelid"
                + "  JOIN pg_namespace n ON n.oid = t.relnamespace"
                + " WHERE n.nspname IN ('compat','ecif','poc','model_cmp')"
                + "   AND t.relkind IN ('r','p') AND a.attnum > 0 AND NOT a.attisdropped")) {
            out.put((String) row.get("column"), (String) row.get("type"));
        }
        return out;
    }

    private static Set<String> primaryKeyColumns(Connection c) throws SQLException {
        Set<String> out = new LinkedHashSet<>();
        for (Map<String, Object> row : Fx.rows(c,
                "SELECT n.nspname || '.' || t.relname || '.' || a.attname AS column"
                + "  FROM pg_constraint k JOIN pg_class t ON t.oid = k.conrelid"
                + "  JOIN pg_namespace n ON n.oid = t.relnamespace"
                + "  JOIN pg_attribute a ON a.attrelid = k.conrelid AND a.attnum = ANY(k.conkey)"
                + " WHERE k.contype = 'p' AND n.nspname IN ('compat','ecif','poc','model_cmp')")) {
            out.add((String) row.get("column"));
        }
        return out;
    }

    private static boolean hasCheckOn(Connection c, String table, String column) throws SQLException {
        return Fx.scalarLong(c,
                "SELECT count(*) FROM pg_constraint k"
                + " WHERE k.conrelid = ?::regclass AND k.contype = 'c'"
                + "   AND (SELECT a.attnum FROM pg_attribute a"
                + "         WHERE a.attrelid = k.conrelid AND a.attname = ?) = ANY(k.conkey)",
                table, column) > 0;
    }

    /** The original data definition lives outside the project tree and may not be reachable here. */
    private static String sourceHash(ScenarioContext ctx) {
        Path source = ctx.home().project().getParent() == null
                ? null : ctx.home().project().getParent().resolve("docs/references/FAS_CIF_TABLE_ORACLE.sql");
        if (source == null || !java.nio.file.Files.isReadable(source)) {
            return "unavailable: the source definition is outside the directories this harness can read";
        }
        return Fx.sha256File(source);
    }
}
