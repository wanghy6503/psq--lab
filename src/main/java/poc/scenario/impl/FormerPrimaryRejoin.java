package poc.scenario.impl;

import poc.db.Db;
import poc.infra.Cluster;
import poc.infra.Docker;
import poc.infra.Patroni;
import poc.infra.Proc;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;
import poc.workload.CanaryWriter;

import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * After a failover the former primary still holds the old timeline. When its management process
 * restarts it must never accept a write, must be rewound (or rebuilt) onto the new timeline and
 * must end up streaming from the new primary with the transactions written in the meantime.
 */
public final class FormerPrimaryRejoin implements Scenario {

    private String site;
    private String oldLeader;
    private final Checks checks = new Checks();

    @Override
    public void prepare(ScenarioContext ctx) {
        site = ctx.primarySite();
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(2));
        oldLeader = ctx.cluster().patroni(site).leaderName();
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        Patroni p = ctx.cluster().patroni(site);
        List<String> hosts = ctx.inventory().names(site, "pg");
        Docker d = ctx.cluster().docker(ctx.inventory().node(oldLeader));
        try (WriteLoad load = new WriteLoad(ctx, "ha09", 20)) {
            Cluster.sleep(Duration.ofSeconds(5));
            ctx.log("killing primary " + oldLeader);
            ctx.faults().kill(oldLeader);
            ctx.cluster().waitFor("a new leader", Duration.ofMinutes(3),
                    () -> p.leader().filter(l -> !l.name().equals(oldLeader) && l.isRunning()).isPresent());
            String newLeader = p.leaderName();
            String marker = UUID.randomUUID().toString();
            // Patroni reports the new leader as soon as it holds the lock; PostgreSQL finishes
            // promotion a few seconds later, so the marker is retried until a writable primary answers.
            ctx.cluster().waitFor("a writable primary for the marker", Duration.ofMinutes(2), () -> {
                try (Connection c = Db.connect(hosts, Db.DATABASE, "postgres", "primary"); Statement st = c.createStatement()) {
                    st.execute("insert into " + CanaryWriter.TABLE + " (op_id, writer, client_ts) values ('" + marker
                            + "', 'ha09-marker', now()) on conflict (op_id) do nothing");
                    return true;
                } catch (java.sql.SQLException e) {
                    return false;
                }
            });
            ctx.log("marker " + marker + " committed on new primary " + newLeader);
            Cluster.sleep(Duration.ofSeconds(5));

            Instant start = Instant.now();
            ctx.log("restarting former primary " + oldLeader);
            ctx.faults().start(oldLeader);
            int writesAccepted = 0;
            int probes = 0;
            Instant deadline = start.plus(Duration.ofMinutes(4));
            boolean streaming = false;
            while (Instant.now().isBefore(deadline) && !streaming) {
                Proc.Result r = d.exec(oldLeader, Duration.ofSeconds(5), null, List.of(), "psql", "-X", "-At", "-d", Db.DATABASE,
                        "-c", "insert into " + CanaryWriter.TABLE + " (op_id, writer, client_ts) values (gen_random_uuid(), 'ha09-probe', now())");
                if (r.ok()) {
                    writesAccepted++;
                }
                if (r.ok() || r.err().contains("read-only")) {
                    probes++;
                }
                streaming = p.members().stream().anyMatch(m -> m.name().equals(oldLeader) && "streaming".equals(m.state())
                        && m.timeline() == p.leader().map(Patroni.Member::timeline).orElse(-1));
                Cluster.sleep(Duration.ofMillis(500));
            }
            ctx.metric("rejoin_s", Duration.between(start, Instant.now()).toMillis() / 1000.0);
            ctx.metric("direct_write_probes_answered", probes);
            ctx.metric("direct_writes_accepted_on_former_primary", writesAccepted);
            String logs = d.run("logs", "--since", start.toString(), oldLeader).err();
            boolean rewound = logs.contains("rewind");
            ctx.metric("pg_rewind_observed", rewound);
            ctx.evidence("former-primary-restart.log", logs);
            Cluster.sleep(Duration.ofSeconds(3));
            String seen = d.exec(oldLeader, Duration.ofSeconds(10), null, List.of(), "psql", "-X", "-At", "-d", Db.DATABASE,
                    "-c", "select count(*) from " + CanaryWriter.TABLE + " where op_id = '" + marker + "'").outTrim();
            ctx.metric("marker_visible_on_former_primary", seen);
            var rec = load.finish();
            checks.safety(writesAccepted == 0, "former primary accepted no direct write while rejoining (" + writesAccepted + ")")
                    .safety(rec.lost().isEmpty(), "acknowledged writes lost = " + rec.lost().size())
                    .safety(load.maxWritable() <= 1, "never more than one writable node")
                    .expect(probes > 0, "the former primary was probed while it rejoined (" + probes + " answered probes)")
                    .expect(streaming, "former primary streams from the new primary on its timeline")
                    .expect("1".equals(seen), "transaction written after the failover is present on the former primary");
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }

    @Override
    public void cleanup(ScenarioContext ctx) {
        if (oldLeader != null && !"running".equals(ctx.cluster().docker(ctx.inventory().node(oldLeader)).state(oldLeader))) {
            ctx.faults().start(oldLeader);
        }
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(4));
    }
}
