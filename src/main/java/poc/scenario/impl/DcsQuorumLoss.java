package poc.scenario.impl;

import poc.infra.Cluster;
import poc.infra.Http;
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
 * The site's etcd loses quorum while PostgreSQL and client paths stay intact.
 * <ul>
 *   <li>failsafe off: the primary can no longer prove it holds the leader lock, so it must stop
 *       accepting writes; no node may become a second writer; writes resume once etcd is back.</li>
 *   <li>failsafe on: the primary may keep accepting writes because every member still confirms it
 *       over the REST API; still never two writers and no acknowledged write lost.</li>
 * </ul>
 */
public final class DcsQuorumLoss implements Scenario {

    /** Leader key TTL plus one loop: by then a primary without DCS access must have demoted. */
    static final Duration DEMOTE_WITHIN = Duration.ofSeconds(45);
    static final Duration OUTAGE = Duration.ofSeconds(75);

    private final boolean failsafe;
    private String site;
    private String leader;
    private List<String> stopped = List.of();
    private final Checks checks = new Checks();

    public DcsQuorumLoss(boolean failsafe) {
        this.failsafe = failsafe;
    }

    @Override
    public void prepare(ScenarioContext ctx) {
        site = ctx.primarySite();
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(2));
        Patroni p = ctx.cluster().patroni(site);
        leader = p.leaderName();
        setFailsafe(ctx, p, failsafe);
        if (failsafe) {
            // The leader publishes the member list it will rely on only after a loop with failsafe on.
            ctx.cluster().waitFor("failsafe member list published", Duration.ofSeconds(60), () -> {
                Http.Response r = new Http(poc.infra.Pki.caFile()).get("https://" + leader + ":8008/failsafe");
                return r.ok() && r.body().contains(leader);
            });
        }
        List<String> etcd = ctx.inventory().names(site, "etcd");
        stopped = etcd.subList(1, etcd.size());
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        try (WriteLoad load = new WriteLoad(ctx, failsafe ? "net05" : "net04", 20)) {
            Cluster.sleep(Duration.ofSeconds(10));
            ctx.log("stopping etcd members " + stopped + " (failsafe_mode=" + failsafe + ")");
            for (String e : stopped) {
                ctx.faults().stop(e);
            }
            Instant lost = Instant.now();
            Cluster.sleep(OUTAGE);
            long acksLate = load.acksBetween(lost.plus(DEMOTE_WITHIN), Instant.now());
            ctx.metric("acks_after_quorum_loss_plus_" + DEMOTE_WITHIN.toSeconds() + "s", acksLate);
            ctx.metric("acks_during_outage", load.acksBetween(lost, Instant.now()));
            ctx.evidence("primary-log-during-outage.txt", ctx.cluster().docker(ctx.inventory().node(leader))
                    .run("logs", "--since", lost.toString(), leader).err());
            Instant restore = Instant.now();
            for (String e : stopped) {
                ctx.faults().start(e);
            }
            ctx.cluster().waitHealthy(site, Duration.ofMinutes(3));
            Instant deadline = Instant.now().plus(Duration.ofMinutes(2));
            while (load.acksBetween(restore, Instant.now()) == 0 && Instant.now().isBefore(deadline)) {
                Cluster.sleep(Duration.ofSeconds(1));
            }
            long acksAfter = load.acksBetween(restore, Instant.now());
            Reconciliation rec = load.finish();
            checks.safety(rec.lost().isEmpty(), "acknowledged writes lost = " + rec.lost().size())
                    .safety(load.maxWritable() <= 1, "never more than one writable node (max " + load.maxWritable() + ")")
                    .expect(acksAfter > 0, "writes resume after etcd quorum returns");
            if (failsafe) {
                checks.expect(acksLate > 0, "with failsafe on the primary keeps accepting writes during the DCS outage (" + acksLate + ")");
            } else {
                checks.safety(acksLate == 0, "with failsafe off no write is acknowledged once the leader lock can no longer be renewed ("
                        + acksLate + " after " + DEMOTE_WITHIN.toSeconds() + " s)");
            }
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }

    @Override
    public void cleanup(ScenarioContext ctx) {
        for (String e : stopped) {
            if (!"running".equals(ctx.cluster().docker(ctx.inventory().node(e)).state(e))) {
                ctx.faults().start(e);
            }
        }
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(3));
        setFailsafe(ctx, ctx.cluster().patroni(site), false);
    }

    private static void setFailsafe(ScenarioContext ctx, Patroni p, boolean on) {
        Http.Response r = p.patchConfig("{\"failsafe_mode\": " + on + "}");
        if (r == null || !r.ok()) {
            throw new IllegalStateException("cannot set failsafe_mode: " + (r == null ? "no answer" : r.status() + " " + r.body()));
        }
        ctx.log("failsafe_mode=" + on);
    }
}
