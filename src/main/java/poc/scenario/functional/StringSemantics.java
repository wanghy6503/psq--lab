package poc.scenario.functional;

import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Text has to survive the round trip unchanged, and the two ways of having no text have to stay
 * apart.
 *
 * <p>The declared length of a column is counted in characters here, so a name of exactly the
 * declared length is accepted whatever it costs in bytes, and one character more is refused rather
 * than cut. Trailing spaces stay. An empty string stays an empty string and does not become an
 * absent value, which is where this database and the source system part company.
 */
public final class StringSemantics implements Scenario {

    private record Case(String name, String value, boolean legal) {
    }

    private static final String NAME_COLUMN = "db_cifpsn_name";
    private static final int DECLARED_LENGTH = 54;

    private final Checks checks = new Checks();
    private final List<Map<String, Object>> results = new ArrayList<>();
    private final Map<String, Object> summary = new LinkedHashMap<>();

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
        }
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        List<Case> cases = List.of(
                new Case("common Han characters", "王志明", true),
                new Case("a character from a supplementary plane", "𠀋三", true),
                new Case("a character from the private use area", "三", true),
                new Case("a base letter followed by a combining mark", "êcole", true),
                new Case("the precomposed form of the same word", "êcole", true),
                new Case("a double quote", "a\"b", true),
                new Case("a backslash", "a\\b", true),
                new Case("a newline", "a\nb", true),
                new Case("a comma and a tab", "a,b\tc", true),
                new Case("trailing and leading spaces", " 王 ", true),
                new Case("exactly the declared length", "王".repeat(DECLARED_LENGTH), true),
                new Case("one character past the declared length", "王".repeat(DECLARED_LENGTH + 1), false),
                new Case("the empty string", "", true),
                new Case("upper case letters", "ABC", true),
                new Case("the same letters in lower case", "abc", true));

        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            c.setAutoCommit(false);
            String pid = Fx.personId(202);
            Fx.update(c, "INSERT INTO ecif.db_cifpsn_dds (db_cifpsn_pidno) VALUES (?)", pid);

            for (Case k : cases) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("case", k.name());
                row.put("characters", k.value().codePointCount(0, k.value().length()));
                row.put("utf8_bytes", k.value().getBytes(StandardCharsets.UTF_8).length);
                row.put("code_points", codePoints(k.value()));

                Savepoint sp = c.setSavepoint();
                try {
                    Fx.update(c, "UPDATE ecif.db_cifpsn_dds SET " + NAME_COLUMN
                            + " = ? WHERE db_cifpsn_pidno = ?", k.value(), pid);
                    Map<String, Object> read = Fx.rows(c, "SELECT " + NAME_COLUMN + " AS value,"
                            + " length(" + NAME_COLUMN + ") AS chars,"
                            + " octet_length(" + NAME_COLUMN + ") AS bytes,"
                            + " " + NAME_COLUMN + " IS NULL AS is_null"
                            + " FROM ecif.db_cifpsn_dds WHERE db_cifpsn_pidno = ?", pid).getFirst();
                    String back = (String) read.get("value");
                    row.put("state", "OK");
                    row.put("read_back_chars", read.get("chars"));
                    row.put("read_back_bytes", read.get("bytes"));
                    row.put("read_back_is_null", read.get("is_null"));
                    row.put("identical", k.value().equals(back));
                    if (k.legal()) {
                        checks.expect(k.value().equals(back),
                                "the value for " + k.name() + " reads back exactly as written");
                        checks.expect(Boolean.FALSE.equals(read.get("is_null")),
                                "the value for " + k.name() + " is a value, not an absent one");
                    } else {
                        checks.expect(false, "a value one character past the declared length was accepted");
                    }
                    c.rollback(sp);
                } catch (SQLException e) {
                    c.rollback(sp);
                    row.put("state", Fx.state(e));
                    row.put("message", Fx.abbreviate(Fx.message(e)));
                    checks.expect(!k.legal(),
                            "the value for " + k.name() + " was refused with " + Fx.state(e));
                    if (!k.legal()) {
                        checks.expect("22001".equals(Fx.state(e)),
                                "a value past the declared length is refused as too long, not cut: " + Fx.state(e));
                    }
                }
                results.add(row);
            }

            // Two rows that differ only in having nothing: one empty, one absent.
            String empty = Fx.personId(203);
            String absent = Fx.personId(204);
            Fx.update(c, "INSERT INTO ecif.db_cifpsn_dds (db_cifpsn_pidno, " + NAME_COLUMN
                    + ") VALUES (?, '')", empty);
            Fx.update(c, "INSERT INTO ecif.db_cifpsn_dds (db_cifpsn_pidno, " + NAME_COLUMN
                    + ") VALUES (?, NULL)", absent);
            List<String> byNull = Fx.column(c, "SELECT db_cifpsn_pidno FROM ecif.db_cifpsn_dds"
                    + " WHERE db_cifpsn_pidno IN (?, ?) AND " + NAME_COLUMN + " IS NULL ORDER BY 1",
                    empty, absent);
            List<String> byEmpty = Fx.column(c, "SELECT db_cifpsn_pidno FROM ecif.db_cifpsn_dds"
                    + " WHERE db_cifpsn_pidno IN (?, ?) AND " + NAME_COLUMN + " = '' ORDER BY 1",
                    empty, absent);
            summary.put("rows_with_an_absent_name", byNull);
            summary.put("rows_with_an_empty_name", byEmpty);
            summary.put("source_difference",
                    "the source system treats an empty string as an absent value; this database does not,"
                    + " so an import has to decide which of the two a blank source field means");
            checks.expect(byNull.equals(List.of(absent)) && byEmpty.equals(List.of(empty)),
                    "an empty name and an absent name are told apart by the query that asks for each");

            // Comparison is case sensitive under the ordering this database was created with.
            boolean caseSensitive = Boolean.FALSE.equals(Fx.scalar(c, "SELECT 'ABC' = 'abc'"));
            boolean caseSensitiveStored = Fx.scalarLong(c,
                    "SELECT count(*) FROM (VALUES ('ABC'),('abc')) v(x) WHERE x = 'abc'") == 1;
            summary.put("case_sensitive_equality", caseSensitive);
            checks.expect(caseSensitive && caseSensitiveStored,
                    "comparison tells upper case from lower case");

            Map<String, Object> collation = Fx.rows(c,
                    "SELECT datcollate, datctype, datlocprovider::text AS provider, datlocale,"
                    + "       datcollversion AS version, pg_encoding_to_char(encoding) AS encoding"
                    + "  FROM pg_database WHERE datname = current_database()").getFirst();
            summary.put("database_collation", collation);
            checks.expect("UTF8".equals(collation.get("encoding")), "the database stores text as UTF-8");

            c.rollback();
        }

        ctx.evidenceJson("string-cases.json", results);
        ctx.evidenceJson("empty-versus-absent.json", summary);
        ctx.metric("cases", results.size());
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

    private static List<String> codePoints(String s) {
        List<String> out = new ArrayList<>();
        s.codePoints().forEach(cp -> out.add(String.format("U+%04X", cp)));
        return out;
    }
}
