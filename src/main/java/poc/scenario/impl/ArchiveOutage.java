package poc.scenario.impl;

import poc.infra.Cluster;
import poc.infra.Docker;
import poc.infra.Pgbackrest;
import poc.infra.Proc;
import poc.ledger.Reconciliation;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The backup repository becomes unreachable for a while. Local transactions must keep committing,
 * WAL must accumulate on the primary with the archive failures visible in statistics, and once the
 * repository returns the backlog must drain and the archive chain must check out again.
 */
public final class ArchiveOutage implements Scenario {

    static final Duration OUTAGE = Duration.ofSeconds(90);

    private String site;
    private String repo;
    private String leader;
    private final Checks checks = new Checks();

    @Override
    public void prepare(ScenarioContext ctx) {
        site = ctx.primarySite();
        repo = ctx.inventory().repoHost(site);
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(2));
        leader = ctx.cluster().patroni(site).leaderName();
    }

    private Map<String, String> archiver(ScenarioContext ctx) {
        Docker d = ctx.cluster().docker(ctx.inventory().node(leader));
        Proc.Result r = d.psql(leader, "postgres",
                "select archived_count, failed_count, coalesce(last_archived_wal,''), coalesce(last_failed_wal,''), "
                        + "(select count(*) from pg_ls_waldir()), pg_walfile_name(pg_current_wal_lsn()) from pg_stat_archiver");
        String[] f = r.outTrim().split("\\|", -1);
        Map<String, String> m = new LinkedHashMap<>();
        m.put("archived_count", f[0]);
        m.put("failed_count", f[1]);
        m.put("last_archived_wal", f[2]);
        m.put("last_failed_wal", f[3]);
        m.put("wal_files", f[4]);
        m.put("current_wal", f[5]);
        return m;
    }

    private void switchWal(ScenarioContext ctx) {
        ctx.cluster().docker(ctx.inventory().node(leader)).psql(leader, "postgres", "select pg_switch_wal()");
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        Docker rd = ctx.cluster().docker(ctx.inventory().node(repo));
        try (WriteLoad load = new WriteLoad(ctx, "res05", 20)) {
            Cluster.sleep(Duration.ofSeconds(5));
            Map<String, String> before = archiver(ctx);
            ctx.metric("archiver_before", before);
            ctx.log("stopping repository " + repo);
            ctx.faults().stop(repo);
            Instant down = Instant.now();
            while (Duration.between(down, Instant.now()).compareTo(OUTAGE) < 0) {
                switchWal(ctx);
                Cluster.sleep(Duration.ofSeconds(10));
            }
            Map<String, String> during = archiver(ctx);
            ctx.metric("archiver_during", during);
            long acksDuring = load.acksBetween(down, Instant.now());
            ctx.metric("acks_during_outage", acksDuring);
            String lastSegment = during.get("current_wal");

            ctx.log("restarting repository " + repo);
            ctx.faults().start(repo);
            Instant up = Instant.now();
            Pgbackrest br = new Pgbackrest(rd, repo, ctx.inventory().stanza());
            switchWal(ctx);
            boolean drained = false;
            Instant deadline = up.plus(Duration.ofMinutes(4));
            while (!drained && Instant.now().isBefore(deadline)) {
                Map<String, String> now = archiver(ctx);
                drained = now.get("last_archived_wal").compareTo(lastSegment) >= 0;
                if (!drained) {
                    Cluster.sleep(Duration.ofSeconds(5));
                }
            }
            ctx.metric("backlog_drained_s", drained ? Duration.between(up, Instant.now()).toMillis() / 1000.0 : null);
            Map<String, String> after = archiver(ctx);
            ctx.metric("archiver_after", after);
            Proc.Result check = br.check();
            ctx.evidence("pgbackrest-check-after.txt", check.out() + check.err());
            Reconciliation rec = load.finish();
            checks.safety(rec.lost().isEmpty(), "acknowledged writes lost = " + rec.lost().size())
                    .expect(acksDuring > 0, "transactions kept committing while the repository was down (" + acksDuring + ")")
                    .expect(Long.parseLong(during.get("failed_count")) > Long.parseLong(before.get("failed_count")),
                            "archive failures visible in pg_stat_archiver (" + before.get("failed_count") + " -> " + during.get("failed_count") + ")")
                    .expect(drained, "archive backlog drained up to " + lastSegment + " after the repository returned")
                    .expect(check.ok(), "pgBackRest check passes after recovery");
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }

    @Override
    public void cleanup(ScenarioContext ctx) {
        if (repo != null && !"running".equals(ctx.cluster().docker(ctx.inventory().node(repo)).state(repo))) {
            ctx.faults().start(repo);
        }
    }
}
