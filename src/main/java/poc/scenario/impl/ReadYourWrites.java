package poc.scenario.impl;

import poc.db.Db;
import poc.infra.Cluster;
import poc.infra.Patroni;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Reads from a standby right after a commit on the primary are not guaranteed to see it, because
 * synchronous replication waits for the standby to flush, not to apply. Waiting until the standby
 * has replayed past the commit LSN must always make the write visible, also when replay is paused
 * artificially and resumed later.
 */
public final class ReadYourWrites implements Scenario {

    static final int ROUNDS = 200;

    private String site;
    private String standby;
    private final Checks checks = new Checks();

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        site = ctx.primarySite();
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(2));
        standby = ctx.cluster().patroni(site).members().stream().filter(m -> !m.isLeader()).map(Patroni.Member::name).findFirst().orElseThrow();
        try (Connection c = Db.connect(ctx.inventory().names(site, "pg"), Db.DATABASE, "postgres", "primary"); Statement st = c.createStatement()) {
            st.execute("create schema if not exists poc_ryw");
            st.execute("create table if not exists poc_ryw.item (id uuid primary key, at timestamptz default now())");
        }
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        List<String> hosts = ctx.inventory().names(site, "pg");
        int immediateMiss = 0;
        int barrierMiss = 0;
        long barrierWaitMaxMs = 0;
        try (Connection primary = Db.connect(hosts, Db.DATABASE, "postgres", "primary");
             Connection replica = Db.connect(List.of(standby), Db.DATABASE, "postgres", "secondary");
             PreparedStatement ins = primary.prepareStatement("insert into poc_ryw.item(id) values (?::uuid)");
             PreparedStatement lsn = primary.prepareStatement("select pg_current_wal_insert_lsn()::text");
             PreparedStatement read = replica.prepareStatement("select count(*) from poc_ryw.item where id = ?::uuid");
             PreparedStatement replayed = replica.prepareStatement("select (pg_last_wal_replay_lsn() >= ?::pg_lsn)::int")) {
            for (int i = 0; i < ROUNDS; i++) {
                String id = UUID.randomUUID().toString();
                ins.setString(1, id);
                ins.executeUpdate();
                String commitLsn = scalar(lsn);
                read.setString(1, id);
                if (!"1".equals(scalar(read))) {
                    immediateMiss++;
                }
                long waited = waitReplay(replayed, commitLsn, Duration.ofSeconds(30));
                barrierWaitMaxMs = Math.max(barrierWaitMaxMs, waited);
                if (!"1".equals(scalar(read))) {
                    barrierMiss++;
                }
            }
            ctx.metric("rounds", ROUNDS);
            ctx.metric("standby", standby);
            ctx.metric("immediate_read_misses", immediateMiss);
            ctx.metric("misses_after_replay_barrier", barrierMiss);
            ctx.metric("barrier_wait_max_ms", barrierWaitMaxMs);

            // Paused replay: the write is invisible until replay resumes, and the barrier waits for it.
            try (Statement st = replica.createStatement()) {
                st.execute("select pg_wal_replay_pause()");
            }
            String id = UUID.randomUUID().toString();
            ins.setString(1, id);
            ins.executeUpdate();
            String commitLsn = scalar(lsn);
            Cluster.sleep(Duration.ofSeconds(2));
            read.setString(1, id);
            String whilePaused = scalar(read);
            Instant resumeAt = Instant.now();
            try (Statement st = replica.createStatement()) {
                st.execute("select pg_wal_replay_resume()");
            }
            long waited = waitReplay(replayed, commitLsn, Duration.ofSeconds(30));
            String afterResume = scalar(read);
            ctx.metric("paused_replay_visible_before_resume", whilePaused);
            ctx.metric("paused_replay_barrier_wait_ms", waited);
            checks.expect(barrierMiss == 0, "every write visible on the standby after waiting for replay past its commit LSN (" + barrierMiss + " misses)")
                    .expect("0".equals(whilePaused), "write not visible on the standby while replay is paused")
                    .expect("1".equals(afterResume), "write visible once replay resumed and passed the commit LSN")
                    .expect(Duration.between(resumeAt, Instant.now()).toSeconds() < 30, "barrier released after replay resumed");
        } finally {
            try (Connection replica = Db.connect(List.of(standby), Db.DATABASE, "postgres", "secondary"); Statement st = replica.createStatement()) {
                st.execute("select pg_wal_replay_resume()");
            } catch (Exception ignored) {
                // Replay was already running.
            }
        }
    }

    private static String scalar(PreparedStatement ps) throws Exception {
        try (ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static long waitReplay(PreparedStatement replayed, String lsn, Duration timeout) throws Exception {
        long t0 = System.nanoTime();
        replayed.setString(1, lsn);
        while (!"1".equals(scalar(replayed)) && System.nanoTime() - t0 < timeout.toNanos()) {
            Thread.sleep(5);
        }
        return (System.nanoTime() - t0) / 1_000_000;
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
