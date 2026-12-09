package poc.scenario.impl;

import poc.db.Db;
import poc.infra.Docker;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * pgaudit records schema changes and privilege changes in the server log with the role that made
 * them; values passed as bind parameters never appear in the log; and the application role cannot
 * alter or remove the database's own audit rows.
 */
public final class AuditCoverage implements Scenario {

    private final Checks checks = new Checks();

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        String site = ctx.primarySite();
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(2));
        List<String> hosts = ctx.inventory().names(site, "pg");
        String leader = ctx.cluster().patroni(site).leaderName();
        Docker d = ctx.cluster().docker(ctx.inventory().node(leader));
        Instant since = Instant.now().minusSeconds(2);
        String tag = "aud" + UUID.randomUUID().toString().substring(0, 8);
        String canary = "CANARY-" + UUID.randomUUID();

        try (Connection su = Db.connect(hosts, Db.DATABASE, "postgres", "primary"); Statement st = su.createStatement()) {
            st.execute("create schema if not exists poc_aud");
            st.execute("create table poc_aud." + tag + " (id int primary key, note text)");
            st.execute("grant select on poc_aud." + tag + " to ecif_ro");
            st.execute("alter role ecif_ro set statement_timeout = '31s'");
            st.execute("alter role ecif_ro reset statement_timeout");
            try (PreparedStatement ps = su.prepareStatement("insert into poc_aud." + tag + " values (1, ?)")) {
                ps.setString(1, canary);
                ps.executeUpdate();
            }
            st.execute("drop table poc_aud." + tag);
        }
        String tampering;
        try (Connection app = Db.connect(hosts, Db.DATABASE, "ecif_app", "primary"); Statement st = app.createStatement()) {
            st.execute("delete from poc.customer_attr_audit");
            tampering = "accepted";
        } catch (SQLException e) {
            tampering = e.getSQLState() + " " + e.getMessage();
        }
        ctx.metric("app_deletes_audit_rows", tampering);
        checks.expect(tampering.startsWith("42501"), "the application role cannot delete audit rows (" + tampering + ")");

        Thread.sleep(2_000);
        String log = d.run(Duration.ofMinutes(1), List.of("logs", "--since", since.toString(), leader)).err();
        List<String> audit = log.lines().filter(l -> l.contains("AUDIT:") && l.contains(tag) || l.contains("AUDIT:") && l.contains("ecif_ro")).toList();
        ctx.evidence("audit-lines.txt", String.join("\n", audit));
        checks.expect(audit.stream().anyMatch(l -> l.contains(",DDL,CREATE TABLE,")), "CREATE TABLE recorded as DDL")
                .expect(audit.stream().anyMatch(l -> l.contains(",DDL,DROP TABLE,")), "DROP TABLE recorded as DDL")
                .expect(audit.stream().anyMatch(l -> l.contains(",ROLE,GRANT,")), "GRANT recorded as a role change")
                .expect(audit.stream().anyMatch(l -> l.contains(",ROLE,ALTER ROLE,")), "ALTER ROLE recorded as a role change")
                .expect(audit.stream().allMatch(l -> l.contains("postgres@")), "every audit line names the role that acted");
        checks.safety(!log.contains(canary), "a value passed as a bind parameter does not appear in the server log");
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
