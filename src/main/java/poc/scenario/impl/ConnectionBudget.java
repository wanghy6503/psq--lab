package poc.scenario.impl;

import poc.db.Db;
import poc.infra.Http;
import poc.infra.Pki;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * The application role exhausts its connection budget. Further application connections must be
 * refused with a clear error while the monitoring role, the superuser and the Patroni REST API keep
 * working, and application connections must succeed again once the budget is released.
 * The budget is enforced per role: exhausting max_connections itself would need several hundred
 * backends, more than the memory limit of a laboratory node allows.
 */
public final class ConnectionBudget implements Scenario {

    static final int LIMIT = 10;

    private String site;
    private int previousLimit = -1;
    private final Checks checks = new Checks();

    private List<String> hosts(ScenarioContext ctx) {
        return ctx.inventory().names(site, "pg");
    }

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        site = ctx.primarySite();
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(2));
        try (Connection c = Db.connect(hosts(ctx), Db.DATABASE, "postgres", "primary"); Statement st = c.createStatement()) {
            try (ResultSet rs = st.executeQuery("select rolconnlimit from pg_roles where rolname = 'ecif_app'")) {
                rs.next();
                previousLimit = rs.getInt(1);
            }
            try (ResultSet rs = st.executeQuery("select current_setting('max_connections'), current_setting('superuser_reserved_connections')")) {
                rs.next();
                ctx.metric("max_connections", rs.getString(1));
                ctx.metric("superuser_reserved_connections", rs.getString(2));
            }
            st.execute("alter role ecif_app connection limit " + LIMIT);
        }
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        List<Connection> held = new ArrayList<>();
        try {
            for (int i = 0; i < LIMIT; i++) {
                held.add(Db.connect(hosts(ctx), Db.DATABASE, "ecif_app", "primary"));
            }
            String refused;
            try {
                Db.connect(hosts(ctx), Db.DATABASE, "ecif_app", "primary").close();
                refused = "accepted";
            } catch (SQLException e) {
                refused = e.getSQLState() + " " + e.getMessage();
            }
            ctx.metric("connection_beyond_budget", refused);
            checks.expect(refused.startsWith("53300"), "application connection beyond the budget refused with 53300 (" + refused + ")");

            int sessions;
            try (Connection mon = Db.connect(hosts(ctx), "postgres", "ecif_monitor", "primary"); Statement st = mon.createStatement();
                 ResultSet rs = st.executeQuery("select count(*) from pg_stat_activity where usename = 'ecif_app'")) {
                rs.next();
                sessions = rs.getInt(1);
            }
            ctx.metric("app_sessions_seen_by_monitor", sessions);
            checks.expect(sessions == LIMIT, "monitoring role still connects and sees " + sessions + " application sessions");
            try (Connection su = Db.connect(hosts(ctx), "postgres", "postgres", "primary"); Statement st = su.createStatement()) {
                st.execute("select 1");
                checks.expect(true, "superuser still connects for recovery commands");
            }
            Http.Response rest = new Http(Pki.caFile()).get("https://" + ctx.cluster().patroni(site).leaderName() + ":8008/patroni");
            checks.expect(rest.ok(), "Patroni REST API still answers");
        } finally {
            for (Connection c : held) {
                c.close();
            }
        }
        try (Connection again = Db.connect(hosts(ctx), Db.DATABASE, "ecif_app", "primary")) {
            checks.expect(again.isValid(5), "application connections succeed again once the budget is released");
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }

    @Override
    public void cleanup(ScenarioContext ctx) throws Exception {
        if (previousLimit != -1 || site != null) {
            try (Connection c = Db.connect(hosts(ctx), Db.DATABASE, "postgres", "primary"); Statement st = c.createStatement()) {
                st.execute("alter role ecif_app connection limit " + previousLimit);
            }
        }
    }
}
