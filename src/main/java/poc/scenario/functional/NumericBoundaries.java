package poc.scenario.functional;

import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The same number written to both layers, at the edges of what each can hold.
 *
 * <p>The landing layer keeps the wide decimal form the source used; the target layer uses the
 * narrowest native integer that covers the source precision and a range constraint of exactly that
 * precision. A value inside the range has to come back unchanged from both. A value outside it has
 * to be refused with a state code, by the constraint or by the type, and never quietly wrapped
 * around or cut down to fit.
 *
 * <p>Nothing is committed: every case runs inside a savepoint that is rolled back, so the data set
 * the other scenarios read is untouched.
 */
public final class NumericBoundaries implements Scenario {

    /** One column under test, in both layers, with the widest value its target type accepts. */
    private record Column(String name, String targetType, String landingType, long bound) {
    }

    private record Probe(String column, String written, boolean expectedLegal, String why) {
    }

    private static final List<Column> COLUMNS = List.of(
            new Column("db_cifpsn_zipno1", "smallint", "numeric(3,0)", 999L),
            new Column("db_cifpsn_ludate", "integer", "numeric(8,0)", 99_999_999L),
            new Column("db_cifpsn_luactno", "bigint", "numeric(12,0)", 999_999_999_999L));

    private final Checks checks = new Checks();
    private final List<Map<String, Object>> results = new ArrayList<>();
    private final Map<String, Object> policy = new LinkedHashMap<>();

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
        }
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        List<Probe> probes = new ArrayList<>();
        for (Column col : COLUMNS) {
            probes.add(new Probe(col.name(), Long.toString(col.bound()), true, "the widest value the source precision allows"));
            probes.add(new Probe(col.name(), Long.toString(-col.bound()), true, "the most negative value the source precision allows"));
            probes.add(new Probe(col.name(), "0", true, "zero"));
            probes.add(new Probe(col.name(), Long.toString(col.bound() + 1), false, "one past the top of the range"));
            probes.add(new Probe(col.name(), Long.toString(-col.bound() - 1), false, "one past the bottom of the range"));
        }
        // A value that would wrap rather than fail if the range were not enforced.
        probes.add(new Probe("db_cifpsn_zipno1", "32768", false, "one past what the native type itself can hold"));
        probes.add(new Probe("db_cifpsn_zipno1", "65536", false, "a value that would read back as zero if it wrapped"));
        // The source type has no fraction; recording what each layer does with one is the point.
        probes.add(new Probe("db_cifpsn_zipno1", "1.5", true, "a fraction the source type cannot represent"));
        probes.add(new Probe("db_cifpsn_zipno1", "2.5", true, "a fraction at the midpoint, to show which way it goes"));
        // The twelve digit account identifier, written and read as an exact decimal.
        probes.add(new Probe("db_cifpsn_luactno", "123456789012", true, "a twelve digit account identifier"));
        probes.add(new Probe("db_cifpsn_luactno", "000000000123", true, "an identifier written with leading zeros"));

        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            c.setAutoCommit(false);
            String pid = Fx.personId(201);
            Fx.update(c, "INSERT INTO ecif.db_cifpsn_dds (db_cifpsn_pidno) VALUES (?)", pid);
            Fx.update(c, "INSERT INTO compat.db_cifpsn_dds (db_cifpsn_pidno) VALUES (?)", pid);

            for (Probe p : probes) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("column", p.column());
                row.put("written", p.written());
                row.put("why", p.why());
                Outcome target = write(c, "ecif", pid, p);
                Outcome landing = write(c, "compat", pid, p);
                row.put("target_state", target.state());
                row.put("target_read_back", target.readBack());
                row.put("landing_state", landing.state());
                row.put("landing_read_back", landing.readBack());
                results.add(row);

                if (p.expectedLegal()) {
                    checks.expect("OK".equals(target.state()),
                            "the target accepts " + p.written() + " in " + p.column() + ": " + target.state());
                    checks.expect("OK".equals(landing.state()),
                            "the landing layer accepts " + p.written() + " in " + p.column() + ": " + landing.state());
                } else {
                    checks.expect(!"OK".equals(target.state()),
                            "the target refuses " + p.written() + " in " + p.column() + " with " + target.state());
                    checks.safety(!"OK".equals(target.state()) || !wrapped(p.written(), target.readBack()),
                            "a value past the range of " + p.column() + " is never stored wrapped around");
                }
                // Whatever each layer does with a value the source type could not hold, both have
                // to do the same thing, or the two copies of the same row stop meaning the same.
                if ("OK".equals(target.state()) && "OK".equals(landing.state())) {
                    checks.expect(target.readBack().compareTo(landing.readBack()) == 0,
                            "both layers store " + p.written() + " in " + p.column() + " as the same number");
                }
            }

            // An exact integer must come back with no rounding and no change of scale.
            BigDecimal exact = writeAndRead(c, "ecif", pid, "db_cifpsn_luactno", "123456789012");
            checks.expect(exact != null && exact.compareTo(new BigDecimal("123456789012")) == 0,
                    "a twelve digit identifier reads back exactly");
            policy.put("twelve_digit_read_back", String.valueOf(exact));

            BigDecimal padded = writeAndRead(c, "ecif", pid, "db_cifpsn_luactno", "000000000123");
            policy.put("leading_zeros_written", "000000000123");
            policy.put("leading_zeros_read_back", String.valueOf(padded));
            policy.put("leading_zeros_claim",
                    "the source stores a number, so the characters it was typed with are not recoverable;"
                    + " a value that needs its leading zeros has to be carried as text instead");
            checks.expect(padded != null && padded.compareTo(new BigDecimal("123")) == 0,
                    "an identifier written with leading zeros reads back as the number it is");

            BigDecimal half = writeAndRead(c, "ecif", pid, "db_cifpsn_zipno1", "1.5");
            policy.put("fraction_1_5_becomes", String.valueOf(half));
            policy.put("fraction_policy",
                    "neither layer can hold a fraction in a column the source declared without one;"
                    + " both round it, so a fraction must be refused before it reaches the database");

            c.rollback();
        }

        policy.put("columns", COLUMNS);
        ctx.evidenceJson("numeric-policy.json", policy);
        ctx.evidenceJson("boundary-matrix.json", results);
        ctx.metric("probes", results.size());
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

    private record Outcome(String state, BigDecimal readBack) {
    }

    private static Outcome write(Connection c, String schema, String pid, Probe p) throws SQLException {
        Savepoint sp = c.setSavepoint();
        try {
            Fx.update(c, "UPDATE " + schema + ".db_cifpsn_dds SET " + p.column()
                    + " = ?::numeric WHERE db_cifpsn_pidno = ?", p.written(), pid);
            BigDecimal back = (BigDecimal) Fx.scalar(c, "SELECT " + p.column() + "::numeric FROM "
                    + schema + ".db_cifpsn_dds WHERE db_cifpsn_pidno = ?", pid);
            c.rollback(sp);
            return new Outcome("OK", back);
        } catch (SQLException e) {
            c.rollback(sp);
            return new Outcome(Fx.state(e), null);
        }
    }

    private static BigDecimal writeAndRead(Connection c, String schema, String pid,
                                           String column, String value) throws SQLException {
        return write(c, schema, pid, new Probe(column, value, true, "")).readBack();
    }

    /** A stored value that differs from what was written and is inside the range has wrapped. */
    private static boolean wrapped(String written, BigDecimal stored) {
        return stored != null && stored.compareTo(new BigDecimal(written)) != 0;
    }
}
