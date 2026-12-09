package poc.scenario.impl;

import poc.infra.Cluster;
import poc.infra.Docker;
import poc.infra.Patroni;
import poc.ledger.Reconciliation;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * One of the two synchronous candidates stops under load. Writes must keep being acknowledged
 * because the remaining standby still satisfies the quorum, Patroni must shrink the synchronous
 * set to the live standby, and it must restore the full set once the stopped standby returns.
 */
public final class SyncCandidateLoss implements Scenario {

    private String site;
    private String stopped;
    private final Checks checks = new Checks();

    @Override
    public void prepare(ScenarioContext ctx) {
        site = ctx.primarySite();
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(2));
        Patroni p = ctx.cluster().patroni(site);
        String leader = p.leaderName();
        stopped = p.members().stream().filter(m -> !m.isLeader()).map(Patroni.Member::name).sorted().toList().getLast();
        ctx.put("leader", leader);
        ctx.metric("ssn_before", ssn(ctx, leader));
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        String leader = ctx.get("leader");
        try (WriteLoad load = new WriteLoad(ctx, "ha05", 30)) {
            Cluster.sleep(Duration.ofSeconds(10));
            Instant stopAt = Instant.now();
            ctx.log("stopping synchronous candidate " + stopped);
            ctx.faults().stop(stopped);
            Instant adjusted = null;
            Instant deadline = Instant.now().plus(Duration.ofSeconds(90));
            while (Instant.now().isBefore(deadline)) {
                String s = ssn(ctx, leader);
                if (!s.contains(stopped) && !s.isBlank()) {
                    adjusted = Instant.now();
                    ctx.metric("ssn_during", s);
                    break;
                }
                Cluster.sleep(Duration.ofSeconds(1));
            }
            ctx.metric("ssn_adjust_s", adjusted == null ? null : Duration.between(stopAt, adjusted).toMillis() / 1000.0);
            Cluster.sleep(Duration.ofSeconds(20));
            long acksWhileDegraded = load.acksBetween(stopAt.plusSeconds(5), Instant.now());
            ctx.metric("acks_while_one_candidate", acksWhileDegraded);
            ctx.log("restarting " + stopped);
            ctx.faults().start(stopped);
            ctx.cluster().waitHealthy(site, Duration.ofMinutes(3));
            Cluster.sleep(Duration.ofSeconds(15));
            String after = ssn(ctx, leader);
            ctx.metric("ssn_after", after);
            Reconciliation rec = load.finish();
            checks.safety(rec.lost().isEmpty(), "acknowledged writes lost = " + rec.lost().size())
                    .safety(load.maxWritable() <= 1, "never more than one writable node")
                    .expect(adjusted != null, "Patroni removed the stopped candidate from synchronous_standby_names")
                    .expect(acksWhileDegraded > 0, "writes kept being acknowledged with one candidate left (" + acksWhileDegraded + ")")
                    .expect(after.contains(stopped), "the returning standby rejoined the synchronous set (" + after + ")");
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }

    @Override
    public void cleanup(ScenarioContext ctx) {
        if (stopped != null && !"running".equals(ctx.cluster().docker(ctx.inventory().node(stopped)).state(stopped))) {
            ctx.faults().start(stopped);
            ctx.cluster().waitHealthy(site, Duration.ofMinutes(3));
        }
    }

    static String ssn(ScenarioContext ctx, String node) {
        Docker d = ctx.cluster().docker(ctx.inventory().node(node));
        return d.exec(node, Duration.ofSeconds(10), null, List.of(), "psql", "-X", "-At", "-d", "postgres",
                "-c", "show synchronous_standby_names").outTrim();
    }
}
