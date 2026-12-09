package poc.scenario.impl;

import poc.infra.Cluster;
import poc.infra.Docker;
import poc.infra.Http;
import poc.infra.Patroni;
import poc.inventory.Inventory;
import poc.ledger.Reconciliation;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;
import poc.workload.CanaryWriter;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every primary-site member takes a turn as primary while writes continue. The standby site must
 * keep following on the new timeline each time, using the permanent slot, with no duplicate
 * replication client names, and must eventually hold every acknowledged write. Cross-site
 * replication is asynchronous, so the lag observed is reported, never claimed to be zero.
 */
public final class StandbySourceSwitch implements Scenario {

    private String primarySite;
    private String standbySite;
    private final Checks checks = new Checks();

    @Override
    public void prepare(ScenarioContext ctx) {
        Inventory inv = ctx.inventory();
        primarySite = inv.primarySite();
        standbySite = inv.sites().keySet().stream().filter(s -> !s.equals(primarySite)).findFirst().orElseThrow();
        ctx.cluster().waitHealthy(primarySite, Duration.ofMinutes(2));
        StandbySite.ensure(ctx, standbySite);
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        Inventory inv = ctx.inventory();
        Patroni a = ctx.cluster().patroni(primarySite);
        Patroni b = ctx.cluster().patroni(standbySite);
        List<Map<String, Object>> rounds = new ArrayList<>();
        try (WriteLoad load = new WriteLoad(ctx, "dr02", 10)) {
            for (String target : inv.names(primarySite, "pg")) {
                Map<String, Object> round = new LinkedHashMap<>();
                round.put("primary", target);
                String leader = a.leaderName();
                if (!target.equals(leader)) {
                    Http.Response r = a.switchover(leader, target);
                    round.put("switchover", r.status());
                    ctx.cluster().waitFor("leader " + target, Duration.ofMinutes(2), () -> target.equals(a.leaderName()));
                    ctx.cluster().waitHealthy(primarySite, Duration.ofMinutes(3));
                }
                int tl = a.leader().orElseThrow().timeline();
                Instant t0 = Instant.now();
                boolean following = false;
                while (!following && Duration.between(t0, Instant.now()).toSeconds() < 120) {
                    String bLeader = b.leaderName();
                    if (bLeader != null) {
                        String s = psql(ctx, bLeader, "select status || ':' || received_tli from pg_stat_wal_receiver");
                        following = s.equals("streaming:" + tl);
                        round.put("standby_receiver", s);
                    }
                    if (!following) {
                        Cluster.sleep(Duration.ofSeconds(2));
                    }
                }
                round.put("standby_following_s", Duration.between(t0, Instant.now()).toMillis() / 1000.0);
                round.put("timeline", tl);
                List<String> dup = new ArrayList<>();
                for (String n : inv.names(primarySite, "pg")) {
                    String d = psql(ctx, n, "select string_agg(application_name, ',') from (select application_name from pg_stat_replication "
                            + "group by application_name having count(*) > 1) x");
                    if (!d.isBlank()) {
                        dup.add(n + ": " + d);
                    }
                }
                round.put("duplicate_application_names", dup);
                round.put("cross_site_replay_lag", psql(ctx, target, "select coalesce(max(replay_lag)::text, 'n/a') from pg_stat_replication "
                        + "where application_name like 'pg-" + standbySite + "%'"));
                checks.expect(following, "standby site streams on timeline " + tl + " after " + target + " became primary")
                        .expect(dup.isEmpty(), "no duplicate replication client names with " + target + " as primary");
                rounds.add(round);
            }
            Reconciliation rec = load.finish();
            checks.safety(rec.lost().isEmpty(), "acknowledged writes lost on the primary site = " + rec.lost().size());
            // The standby site must converge on every acknowledged write once it has replayed past the end.
            String endLsn = psql(ctx, a.leaderName(), "select pg_current_wal_lsn()");
            String bLeader = b.leaderName();
            ctx.cluster().waitFor("standby site replay past " + endLsn, Duration.ofMinutes(3),
                    () -> "t".equals(psql(ctx, bLeader, "select pg_last_wal_replay_lsn() >= '" + endLsn + "'::pg_lsn")));
            String onA = psql(ctx, a.leaderName(), "select count(*) from " + CanaryWriter.TABLE + " where writer like 'dr02-%'");
            String onB = psql(ctx, bLeader, "select count(*) from " + CanaryWriter.TABLE + " where writer like 'dr02-%'");
            ctx.metric("rows_primary_site", onA);
            ctx.metric("rows_standby_site", onB);
            checks.expect(onA.equals(onB), "standby site converged on every row written during the switchovers (" + onA + " vs " + onB + ")");
        }
        ctx.evidenceJson("rounds.json", rounds);
    }

    private static String psql(ScenarioContext ctx, String node, String sql) {
        Docker d = ctx.cluster().docker(ctx.inventory().node(node));
        return d.psql(node, "ecif", sql).outTrim();
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
