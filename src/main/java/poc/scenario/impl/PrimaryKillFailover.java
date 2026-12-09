package poc.scenario.impl;

import com.zaxxer.hikari.HikariDataSource;
import poc.db.Db;
import poc.infra.Cluster;
import poc.infra.Json;
import poc.infra.Patroni;
import poc.ledger.Ledger;
import poc.ledger.Reconciliation;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;
import poc.workload.CanaryWriter;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Abrupt death of the primary under a steady write load. Patroni must promote a quorum-synchronous
 * standby on its own, the driver must find the new primary, and every write the old primary
 * acknowledged must exist afterwards. Afterwards the former primary is restarted and must rejoin
 * the cluster as a replica.
 */
public final class PrimaryKillFailover implements Scenario {

    /** Leader key TTL (30 s) plus two Patroni loop intervals plus promotion slack. */
    static final Duration MAX_FAILOVER = Duration.ofSeconds(60);
    static final int RATE = 40;

    private String site;
    private List<String> hosts;
    private String oldLeader;

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        site = ctx.primarySite();
        hosts = ctx.inventory().names(site, "pg");
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(2));
        Patroni p = ctx.cluster().patroni(site);
        oldLeader = p.leaderName();
        ctx.put("timeline_before", p.leader().orElseThrow().timeline());
        ctx.evidenceJson("members-before.json", p.members());
        try (Connection c = Db.connect(hosts, Db.DATABASE, "postgres", "primary"); Statement st = c.createStatement()) {
            st.execute(CanaryWriter.DDL);
            st.execute("truncate " + CanaryWriter.TABLE);
        }
        ctx.log("initial leader " + oldLeader);
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        Patroni p = ctx.cluster().patroni(site);
        try (HikariDataSource ds = Db.pool(hosts, Db.DATABASE, "postgres", 8, "ha03");
             Ledger ledger = new Ledger(ctx.evidenceDir().resolve("ledger.jsonl"));
             CanaryWriter w = new CanaryWriter(ds, ledger, "ha03", RATE)) {
            w.start();
            Cluster.sleep(Duration.ofSeconds(15));
            Instant killAt = Instant.now();
            ctx.log("killing primary " + oldLeader);
            ctx.faults().kill(oldLeader);

            String newLeader = null;
            int maxLeaders = 0;
            Instant deadline = killAt.plus(Duration.ofMinutes(3));
            while (Instant.now().isBefore(deadline)) {
                List<Patroni.Member> ms = p.members();
                long leaders = ms.stream().filter(m -> m.isLeader() && m.isRunning()).count();
                maxLeaders = Math.max(maxLeaders, (int) leaders);
                var l = ms.stream().filter(m -> m.isLeader() && m.isRunning() && !m.name().equals(oldLeader)).findFirst();
                if (l.isPresent()) {
                    newLeader = l.get().name();
                    break;
                }
                Cluster.sleep(Duration.ofMillis(500));
            }
            Duration promote = Duration.between(killAt, Instant.now());
            ctx.log("new leader " + newLeader + " after " + promote.toMillis() + " ms");
            ctx.put("new_leader", newLeader);
            ctx.put("max_concurrent_leaders", maxLeaders);
            ctx.metric("failover_detect_and_promote_s", promote.toMillis() / 1000.0);

            Cluster.sleep(Duration.ofSeconds(30));
            w.stop();
            ctx.metric("client_outage_s", w.longestAckGap(killAt.minusSeconds(1)).toMillis() / 1000.0);
            ctx.metric("writer", w.stats());
            ctx.metric("timeline_before", ctx.<Integer>get("timeline_before"));
            p.leader().ifPresent(l -> ctx.metric("timeline_after", l.timeline()));
            ctx.evidenceJson("members-after-failover.json", p.members());
            ctx.evidence("patroni-metrics-new-leader.txt", newLeader == null ? "" : p.metrics(newLeader));
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) throws Exception {
        Set<String> inDb = new HashSet<>();
        try (Connection c = Db.connect(hosts, Db.DATABASE, "postgres", "primary"); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("select op_id::text from " + CanaryWriter.TABLE)) {
            while (rs.next()) {
                inDb.add(rs.getString(1));
            }
        }
        Ledger.Summary s = Ledger.read(ctx.evidenceDir().resolve("ledger.jsonl"));
        Reconciliation rec = Reconciliation.of(s, inDb);
        ctx.metric("reconciliation", rec.toMap());
        ctx.metric("ledger_sha256", Ledger.sha256(ctx.evidenceDir().resolve("ledger.jsonl")));
        ctx.evidence("lost-ops.json", Json.write(rec.lost()));

        String newLeader = ctx.get("new_leader");
        double promote = (double) ctx.metrics().get("failover_detect_and_promote_s");
        Checks c = new Checks()
                .safety(rec.lost().isEmpty(), "acknowledged writes lost = " + rec.lost().size())
                .safety(ctx.<Integer>get("max_concurrent_leaders") <= 1, "never more than one running leader")
                .expect(rec.phantom() == 0, "rows without a ledger intent = " + rec.phantom())
                .expect(newLeader != null && !newLeader.equals(oldLeader), "a different member was promoted (" + newLeader + ")")
                .expect(promote <= MAX_FAILOVER.toSeconds(), "promotion within " + MAX_FAILOVER.toSeconds() + " s (" + promote + " s)")
                .expect(rec.acked() > 0 && s.acked().size() > RATE * 15 / 2, "writes acknowledged before and after the failover");
        return Verdict.of(c);
    }

    @Override
    public void cleanup(ScenarioContext ctx) {
        if (oldLeader == null || "running".equals(ctx.cluster().docker(ctx.inventory().node(oldLeader)).state(oldLeader))) {
            return;
        }
        Instant t0 = Instant.now();
        ctx.log("restarting former primary " + oldLeader);
        ctx.faults().start(oldLeader);
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(4));
        ctx.metric("former_primary_rejoin_s", Duration.between(t0, Instant.now()).toMillis() / 1000.0);
        ctx.evidenceJson("members-after-rejoin.json", ctx.cluster().patroni(site).members());
    }
}
