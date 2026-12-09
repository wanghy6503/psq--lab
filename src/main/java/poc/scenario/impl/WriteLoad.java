package poc.scenario.impl;

import com.zaxxer.hikari.HikariDataSource;
import poc.db.Db;
import poc.infra.Docker;
import poc.infra.Json;
import poc.ledger.Ledger;
import poc.ledger.Reconciliation;
import poc.scenario.ScenarioContext;
import poc.workload.CanaryWriter;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A steady open-loop write load recorded in a client ledger, plus a probe that samples how many
 * PostgreSQL nodes accept writes. Fault scenarios start it, inject their fault, and reconcile the
 * ledger against the database at the end.
 */
final class WriteLoad implements AutoCloseable {

    private final ScenarioContext ctx;
    private final String writer;
    private final List<String> hosts;
    private final HikariDataSource ds;
    private final Ledger ledger;
    private final CanaryWriter canary;
    private final AtomicBoolean probing = new AtomicBoolean(true);
    private final AtomicInteger maxWritable = new AtomicInteger();
    private final Thread probe;

    WriteLoad(ScenarioContext ctx, String writer, int rate) throws Exception {
        this.ctx = ctx;
        this.writer = writer + "-" + Instant.now().toEpochMilli();
        this.hosts = ctx.inventory().names(ctx.primarySite(), "pg");
        try (Connection c = Db.connect(hosts, Db.DATABASE, "postgres", "primary"); Statement st = c.createStatement()) {
            st.execute(CanaryWriter.DDL);
        }
        this.ds = Db.pool(hosts, Db.DATABASE, "postgres", 8, writer);
        this.ledger = new Ledger(ctx.evidenceDir().resolve("ledger.jsonl"));
        this.canary = new CanaryWriter(ds, ledger, this.writer, rate);
        this.probe = Thread.ofPlatform().name("writable-probe").daemon().start(this::probeLoop);
        canary.start();
    }

    /**
     * Every second: how many nodes are running and not in recovery, read over each node's local
     * socket. Nodes are probed in parallel so one sweep is a near-simultaneous snapshot; a sequential sweep
     * that straddles a role change could otherwise count the old and the new primary together.
     * Each sweep is appended to writable-probe.jsonl so any count above one can be adjudicated.
     */
    private void probeLoop() {
        java.nio.file.Path log = ctx.evidenceDir().resolve("writable-probe.jsonl");
        while (probing.get()) {
            Instant at = Instant.now();
            Map<String, String> states = new java.util.concurrent.ConcurrentSkipListMap<>();
            List<Thread> ts = hosts.stream().map(h -> Thread.ofVirtual().start(() -> {
                Docker d = ctx.cluster().docker(ctx.inventory().node(h));
                var r = d.exec(h, Duration.ofSeconds(5), null, List.of(), "psql", "-X", "-At", "-d", "postgres",
                        "-c", "select pg_is_in_recovery()");
                states.put(h, r.ok() ? ("f".equals(r.outTrim()) ? "writable" : "recovery") : "no-answer");
            })).toList();
            for (Thread t : ts) {
                try {
                    t.join();
                } catch (InterruptedException e) {
                    return;
                }
            }
            int writable = (int) states.values().stream().filter("writable"::equals).count();
            maxWritable.accumulateAndGet(writable, Math::max);
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("at", at.toString());
            line.put("writable", writable);
            line.put("nodes", states);
            try {
                java.nio.file.Files.writeString(log, Json.compact(line) + "\n", java.nio.file.StandardOpenOption.CREATE,
                        java.nio.file.StandardOpenOption.APPEND);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            try {
                Thread.sleep(1_000);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    CanaryWriter canary() {
        return canary;
    }

    /** Acknowledgements whose commit time falls strictly inside the interval. */
    long acksBetween(Instant from, Instant to) {
        return canary.ackTimes().stream().filter(t -> t.isAfter(from) && t.isBefore(to)).count();
    }

    int maxWritable() {
        return maxWritable.get();
    }

    /** Stops the load, reconciles the ledger with the database and records the standard metrics. */
    Reconciliation finish() throws Exception {
        canary.stop();
        probing.set(false);
        probe.interrupt();
        ledger.close();
        Set<String> inDb = new HashSet<>();
        Instant deadline = Instant.now().plus(Duration.ofMinutes(3));
        while (true) {
            try (Connection c = Db.connect(hosts, Db.DATABASE, "postgres", "primary");
                 PreparedStatement ps = c.prepareStatement("select op_id::text from " + CanaryWriter.TABLE + " where writer = ?")) {
                ps.setString(1, writer);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        inDb.add(rs.getString(1));
                    }
                }
                break;
            } catch (java.sql.SQLException e) {
                // The cluster may still be recovering from the fault; reconciliation needs a primary.
                if (Instant.now().isAfter(deadline)) {
                    throw e;
                }
                Thread.sleep(3_000);
            }
        }
        Reconciliation rec = Reconciliation.of(Ledger.read(ledger.file()), inDb);
        ctx.metric("writer", canary.stats());
        ctx.metric("reconciliation", rec.toMap());
        ctx.metric("max_writable_nodes", maxWritable.get());
        ctx.metric("ledger_sha256", Ledger.sha256(ledger.file()));
        return rec;
    }

    @Override
    public void close() {
        canary.stop();
        probing.set(false);
        probe.interrupt();
        ds.close();
    }
}
