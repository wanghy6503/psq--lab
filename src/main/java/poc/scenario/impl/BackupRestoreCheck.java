package poc.scenario.impl;

import poc.db.Db;
import poc.infra.Docker;
import poc.infra.Pgbackrest;
import poc.infra.Proc;
import poc.inventory.Inventory;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Full backup taken from a standby into the encrypted repository, then restored into an isolated
 * instance that shares nothing with the cluster except read access to the repository. The restored
 * data must match what the primary held when the backup was taken.
 */
public final class BackupRestoreCheck implements Scenario {

    static final String MARKER_DDL = """
            create schema if not exists poc_rec;
            drop table if exists poc_rec.marker;
            create table poc_rec.marker (id int primary key, payload text not null);
            insert into poc_rec.marker
              select g, md5(g::text) || repeat('x', g % 50) from generate_series(1, 5000) g;
            """;
    static final String FINGERPRINT = "select count(*) || ':' || md5(string_agg(id || '=' || payload, ',' order by id)) from poc_rec.marker";

    private String site;

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        site = ctx.primarySite();
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(2));
        try (Connection c = Db.connect(ctx.inventory().names(site, "pg"), Db.DATABASE, "postgres", "primary");
             Statement st = c.createStatement()) {
            st.execute(MARKER_DDL);
            ctx.put("expected", fingerprint(st));
        }
        ctx.log("marker fingerprint " + ctx.get("expected"));
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        Inventory inv = ctx.inventory();
        String repo = inv.repoHost(site);
        Docker docker = ctx.cluster().docker(inv.node(repo));
        Pgbackrest br = new Pgbackrest(docker, repo, inv.stanza());

        Instant t0 = Instant.now();
        Proc.Result backup = br.backup("full");
        ctx.metric("backup_s", Duration.between(t0, Instant.now()).toMillis() / 1000.0);
        ctx.evidence("backup.log", backup.out() + backup.err());
        backup.check();
        ctx.evidence("pgbackrest-info.json", br.info().out());
        String label = br.infoJson().path("backup").get(br.infoJson().path("backup").size() - 1).path("label").asText();
        ctx.put("label", label);
        ctx.log("backup " + label + " done");

        try (IsolatedRestore copy = IsolatedRestore.start(ctx, site,
                List.of("--set=" + label, "--type=immediate", "--target-action=promote"))) {
            ctx.put("restored", copy.psql(Db.DATABASE, FINGERPRINT).check().outTrim());
            ctx.evidence("restored-instance.log", copy.serverLog());
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        String expected = ctx.get("expected");
        String restored = ctx.get("restored");
        ctx.metric("expected_fingerprint", expected);
        ctx.metric("restored_fingerprint", restored);
        ctx.metric("backup_label", ctx.get("label"));
        Checks c = new Checks()
                .safety(expected != null && expected.equals(restored), "restored marker data identical to the primary (" + restored + ")")
                .expect(ctx.get("label") != null, "backup recorded in repository info");
        return Verdict.of(c);
    }

    private static String fingerprint(Statement st) throws Exception {
        try (ResultSet rs = st.executeQuery(FINGERPRINT)) {
            rs.next();
            return rs.getString(1);
        }
    }
}
