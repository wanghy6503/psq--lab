package poc.scenario.impl;

import poc.infra.Cluster;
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
 * Both standbys stop while the primary and the DCS stay healthy. Under strict synchronous mode no
 * write may be acknowledged while no standby can confirm it; writes resume once one standby is back.
 * Transactions that were waiting for confirmation are committed locally and surface later, which the
 * ledger records as unknown outcomes that resolved to committed.
 */
public final class AllStandbysLost implements Scenario {

    /** Commits already in flight when the second standby stopped may still be confirmed briefly. */
    static final Duration GRACE = Duration.ofSeconds(3);

    private String site;
    private List<String> replicas = List.of();
    private final Checks checks = new Checks();

    @Override
    public void prepare(ScenarioContext ctx) {
        site = ctx.primarySite();
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(2));
        replicas = ctx.cluster().patroni(site).members().stream().filter(m -> !m.isLeader()).map(Patroni.Member::name).toList();
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        try (WriteLoad load = new WriteLoad(ctx, "ha06", 20)) {
            Cluster.sleep(Duration.ofSeconds(10));
            ctx.log("stopping both standbys " + replicas);
            Thread[] ts = replicas.stream().map(r -> Thread.ofVirtual().start(() -> ctx.faults().stop(r))).toArray(Thread[]::new);
            for (Thread t : ts) {
                t.join();
            }
            Instant bothDown = Instant.now();
            Cluster.sleep(Duration.ofSeconds(40));
            Instant restart = Instant.now();
            long acksWithoutStandby = load.acksBetween(bothDown.plus(GRACE), restart);
            ctx.metric("acks_without_any_standby", acksWithoutStandby);
            ctx.log("restarting " + replicas.getFirst());
            ctx.faults().start(replicas.getFirst());
            Instant resumed = null;
            Instant deadline = Instant.now().plus(Duration.ofMinutes(3));
            while (Instant.now().isBefore(deadline) && resumed == null) {
                if (load.acksBetween(restart, Instant.now()) > 0) {
                    resumed = Instant.now();
                }
                Cluster.sleep(Duration.ofSeconds(1));
            }
            ctx.metric("write_resume_after_standby_start_s", resumed == null ? null : Duration.between(restart, resumed).toMillis() / 1000.0);
            ctx.faults().start(replicas.getLast());
            ctx.cluster().waitHealthy(site, Duration.ofMinutes(3));
            Cluster.sleep(Duration.ofSeconds(5));
            Reconciliation rec = load.finish();
            checks.safety(rec.lost().isEmpty(), "acknowledged writes lost = " + rec.lost().size())
                    .safety(acksWithoutStandby == 0, "no write acknowledged while no standby could confirm it (" + acksWithoutStandby + ")")
                    .safety(load.maxWritable() <= 1, "never more than one writable node")
                    .expect(resumed != null, "writes resumed once one standby returned");
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }

    @Override
    public void cleanup(ScenarioContext ctx) {
        for (String r : replicas) {
            if (!"running".equals(ctx.cluster().docker(ctx.inventory().node(r)).state(r))) {
                ctx.faults().start(r);
            }
        }
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(3));
    }
}
