package poc.scenario.impl;

import poc.db.Db;
import poc.infra.Cluster;
import poc.infra.Docker;
import poc.infra.Pgbackrest;
import poc.inventory.Inventory;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.time.Duration;
import java.util.List;

/**
 * Recovery to an exact point in time. Three identifiable transactions surround the target: one
 * before it, the target itself, and a damaging one after it (a wrong delete). Restoring to the target
 * time, inclusive, must keep the first two and must not contain the damage. The target is taken from
 * the server's own clock and written with an explicit UTC offset, so no time zone is assumed.
 */
public final class PointInTimeRecovery implements Scenario {

    private final Checks checks = new Checks();

    @Override
    public void execute(ScenarioContext ctx) {
        Inventory inv = ctx.inventory();
        String site = ctx.primarySite();
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(2));
        String leader = ctx.cluster().patroni(site).leaderName();
        Docker d = ctx.cluster().docker(inv.node(leader));
        String repo = inv.repoHost(site);
        Pgbackrest br = new Pgbackrest(ctx.cluster().docker(inv.node(repo)), repo, inv.stanza());
        checks.expect(br.backup("full").ok(), "base backup taken");

        d.psql(leader, Db.DATABASE, "create schema if not exists poc_pitr; drop table if exists poc_pitr.marker; "
                + "create table poc_pitr.marker (tag text primary key, at timestamptz default clock_timestamp())").check();
        d.psql(leader, Db.DATABASE, "insert into poc_pitr.marker(tag) values ('before')").check();
        d.psql(leader, Db.DATABASE, "insert into poc_pitr.marker(tag) values ('target')").check();
        // The target is the commit time of the 'target' transaction as the server recorded it.
        String target = d.psql(leader, Db.DATABASE, "select to_char(pg_xact_commit_timestamp(xmin) at time zone 'UTC', "
                + "'YYYY-MM-DD HH24:MI:SS.US') || '+00' from poc_pitr.marker where tag = 'target'").check().outTrim();
        Cluster.sleep(Duration.ofSeconds(2));
        d.psql(leader, Db.DATABASE, "insert into poc_pitr.marker(tag) values ('after'); delete from poc_pitr.marker where tag = 'before'").check();
        String lastWal = d.psql(leader, "postgres", "select pg_walfile_name(pg_switch_wal())").check().outTrim();
        ctx.cluster().waitFor("WAL up to the damage archived", Duration.ofMinutes(3), () ->
                d.psql(leader, "postgres", "select coalesce(last_archived_wal, '') >= '" + lastWal + "' from pg_stat_archiver").outTrim().equals("t"));
        ctx.metric("recovery_target_time", target);

        try (IsolatedRestore copy = IsolatedRestore.start(ctx, site,
                // pgBackRest stops after the target by default (inclusive); --target-exclusive would stop before it.
                List.of("--type=time", "--target=" + target, "--target-action=promote"))) {
            String tags = copy.psql(Db.DATABASE, "select string_agg(tag, ',' order by tag) from poc_pitr.marker").check().outTrim();
            String stoppedAt = copy.exec("sh", "-c", "grep -E 'recovery stopping|last completed transaction' "
                    + "/var/lib/postgresql/data/restore.log | tail -2").out().strip();
            ctx.metric("restored_tags", tags);
            ctx.metric("recovery_stop", stoppedAt);
            checks.safety(tags.contains("before") && tags.contains("target"), "transactions up to and including the target are present (" + tags + ")")
                    .safety(!tags.contains("after"), "the transaction after the target is absent")
                    .expect(stoppedAt.contains("recovery stopping"), "recovery stopped at the requested target rather than at the end of WAL");
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
