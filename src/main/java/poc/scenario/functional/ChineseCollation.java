package poc.scenario.functional;

import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Ordering Chinese text is a choice, not a property of the data. The database was created with byte
 * ordering, which is stable and fast and is not an order a reader would call sorted; the two
 * collations added alongside it supply reading orders where a query asks for one.
 *
 * <p>The sample includes characters from beyond the common range and from the area set aside for
 * characters an organisation defines itself. Those have to come back with the same code points they
 * went in with. Whether anyone can see them is a question about fonts on the reader's machine, not
 * about the database, and that limit is written into the evidence rather than tested here.
 *
 * <p>An ordering also has a version. When the library that defines it changes, indexes built under
 * the old one are no longer trustworthy, so the check that the database can notice that is part of
 * this scenario.
 */
public final class ChineseCollation implements Scenario {

    private static final List<String> SAMPLE = List.of(
            "一", "乙", "丁", "七", "九", "人", "王", "陳",
            "𠀋",   // a character from a supplementary plane
            "",          // a character from the area reserved for private definitions
            "Ａ",              // a full width letter
            "A", "a", "1", "１");

    private final Checks checks = new Checks();
    private final Map<String, Object> report = new LinkedHashMap<>();

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
        }
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        try (Connection loader = Fx.as(ctx, "ecif_loader"); Connection ro = Fx.as(ctx, "ecif_ro")) {
            for (int i = 0; i < SAMPLE.size(); i++) {
                Fx.update(loader, "INSERT INTO ecif.db_cifpsn_dds (db_cifpsn_pidno, db_cifpsn_name)"
                        + " VALUES (?, ?)", Fx.personId(100 + i), SAMPLE.get(i));
            }

            List<Map<String, Object>> collations = Fx.rows(ro,
                    "SELECT c.collname AS name, n.nspname AS schema, c.collprovider::text AS provider,"
                    + "       c.collcollate AS locale, c.collversion AS recorded_version,"
                    + "       pg_collation_actual_version(c.oid) AS actual_version"
                    + "  FROM pg_collation c JOIN pg_namespace n ON n.oid = c.collnamespace"
                    + " WHERE n.nspname = 'ecif' ORDER BY 1");
            report.put("collations", collations);
            checks.expect(collations.size() >= 2, "the reading orders this model uses are present");

            Map<String, Object> database = Fx.rows(ro,
                    "SELECT datlocprovider::text AS provider, datlocale AS locale,"
                    + "       datcollversion AS recorded_version,"
                    + "       pg_encoding_to_char(encoding) AS encoding"
                    + "  FROM pg_database WHERE datname = current_database()").getFirst();
            report.put("database_default_ordering", database);
            report.put("provider_note", "the database default comes from the built-in provider, so the"
                    + " comparison below is against byte ordering rather than against an operating"
                    + " system library");

            String query = "SELECT db_cifpsn_name FROM ecif.db_cifpsn_dds"
                    + " WHERE db_cifpsn_pidno LIKE 'T9%' ORDER BY db_cifpsn_name";
            List<String> byBytes = Fx.column(ro, query);
            List<String> byStroke = Fx.column(ro, query.replace("ORDER BY db_cifpsn_name",
                    "ORDER BY db_cifpsn_name COLLATE ecif.zh_hant_stroke"));
            List<String> byHant = Fx.column(ro, query.replace("ORDER BY db_cifpsn_name",
                    "ORDER BY db_cifpsn_name COLLATE ecif.zh_hant"));
            report.put("order_by_bytes", byBytes);
            report.put("order_by_stroke_count", byStroke);
            report.put("order_by_traditional_chinese", byHant);

            checks.expect(!byBytes.equals(byStroke),
                    "the reading order differs from byte order, which is the reason it exists");
            checks.expect(position(byStroke, "一") < position(byStroke, "丁")
                            && position(byStroke, "丁") < position(byStroke, "𠀋"),
                    "stroke order puts a one stroke character before a two stroke one and that before"
                    + " a three stroke one");
            checks.expect(position(byBytes, "A") < position(byBytes, "一"),
                    "byte order puts a plain letter before any Han character");

            // Range queries follow the ordering they are asked to use.
            List<String> rangeStroke = Fx.column(ro,
                    "SELECT db_cifpsn_name FROM ecif.db_cifpsn_dds"
                    + " WHERE db_cifpsn_pidno LIKE 'T9%'"
                    + "   AND db_cifpsn_name COLLATE ecif.zh_hant_stroke BETWEEN '一' AND '人'"
                    + " ORDER BY db_cifpsn_name COLLATE ecif.zh_hant_stroke");
            List<String> rangeBytes = Fx.column(ro,
                    "SELECT db_cifpsn_name FROM ecif.db_cifpsn_dds"
                    + " WHERE db_cifpsn_pidno LIKE 'T9%' AND db_cifpsn_name BETWEEN '一' AND '人'"
                    + " ORDER BY db_cifpsn_name");
            report.put("range_in_stroke_order", rangeStroke);
            report.put("range_in_byte_order", rangeBytes);
            checks.expect(!rangeStroke.equals(rangeBytes),
                    "a range means different things under different orderings, and both are recorded");

            // Every ordering here still treats two different characters as different.
            long distinctStroke = Fx.scalarLong(ro,
                    "SELECT count(DISTINCT db_cifpsn_name COLLATE ecif.zh_hant_stroke)"
                    + " FROM ecif.db_cifpsn_dds WHERE db_cifpsn_pidno LIKE 'T9%'");
            long distinctBytes = Fx.scalarLong(ro,
                    "SELECT count(DISTINCT db_cifpsn_name) FROM ecif.db_cifpsn_dds"
                    + " WHERE db_cifpsn_pidno LIKE 'T9%'");
            report.put("distinct_under_stroke_order", distinctStroke);
            report.put("distinct_under_byte_order", distinctBytes);
            checks.expect(distinctStroke == SAMPLE.size() && distinctBytes == SAMPLE.size(),
                    "no ordering here merges two characters that are not the same");

            // Code points have to survive the round trip untouched.
            List<Map<String, Object>> roundTrip = new ArrayList<>();
            boolean lossless = true;
            for (int i = 0; i < SAMPLE.size(); i++) {
                String written = SAMPLE.get(i);
                Map<String, Object> read = Fx.rows(ro,
                        "SELECT db_cifpsn_name AS value, length(db_cifpsn_name) AS chars,"
                        + "       octet_length(db_cifpsn_name) AS bytes,"
                        + "       encode(convert_to(db_cifpsn_name, 'UTF8'), 'hex') AS utf8"
                        + "  FROM ecif.db_cifpsn_dds WHERE db_cifpsn_pidno = ?", Fx.personId(100 + i)).getFirst();
                Map<String, Object> row = new LinkedHashMap<>(read);
                row.put("written_code_points", codePoints(written));
                row.put("written_utf8", hex(written));
                row.put("identical", written.equals(read.get("value"))
                        && hex(written).equals(read.get("utf8")));
                lossless &= Boolean.TRUE.equals(row.get("identical"));
                roundTrip.add(row);
            }
            report.put("code_point_round_trip", roundTrip);
            checks.safety(lossless, "every character comes back with the code points it went in with");

            // The database can tell when the library behind an ordering has moved.
            List<Map<String, Object>> drifted = Fx.rows(ro,
                    "SELECT c.collname AS name, c.collversion AS recorded,"
                    + "       pg_collation_actual_version(c.oid) AS actual"
                    + "  FROM pg_collation c"
                    + " WHERE c.collversion IS NOT NULL"
                    + "   AND c.collversion <> pg_collation_actual_version(c.oid)");
            report.put("orderings_whose_library_has_moved", drifted);
            report.put("version_check_query",
                    "a recorded version that differs from the current one is how a changed ordering"
                    + " becomes visible; the database reports it rather than silently reordering,"
                    + " and indexes built under the old one have to be rebuilt");
            checks.expect(drifted.isEmpty(),
                    "no ordering in use has moved under the indexes built on it");

            report.put("display_limit", "whether a reader can see a character from the privately"
                    + " defined area depends on the fonts installed where it is displayed;"
                    + " the database neither provides nor guarantees that");
        }

        ctx.evidenceJson("collation-report.json", report);
        ctx.metric("sample_size", SAMPLE.size());
    }

    private static int position(List<String> order, String value) {
        return order.indexOf(value);
    }

    private static List<String> codePoints(String s) {
        List<String> out = new ArrayList<>();
        s.codePoints().forEach(cp -> out.add(String.format("U+%04X", cp)));
        return out;
    }

    private static String hex(String s) {
        StringBuilder b = new StringBuilder();
        for (byte x : s.getBytes(StandardCharsets.UTF_8)) {
            b.append(String.format("%02x", x));
        }
        return b.toString();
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
