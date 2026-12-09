package poc.workload;

import com.zaxxer.hikari.HikariDataSource;
import org.HdrHistogram.Histogram;
import poc.ledger.Ledger;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Open-loop writer: inserts one row per scheduled tick whatever the latency of earlier inserts, so
 * an outage shows up as errors and latency instead of silently lowering the offered load. Each
 * insert is recorded in the client ledger before it is sent and after its outcome is known.
 */
public final class CanaryWriter implements AutoCloseable {

    public static final String TABLE = "poc_ha.canary";

    /** DDL for the canary table; it is owned by the role the writer connects as. */
    public static final String DDL = """
            create schema if not exists poc_ha;
            create table if not exists poc_ha.canary (
                op_id     uuid primary key,
                writer    text not null,
                client_ts timestamptz not null,
                server_ts timestamptz not null default clock_timestamp()
            );
            """;

    private final HikariDataSource ds;
    private final Ledger ledger;
    private final String writerName;
    private final int ratePerSecond;
    private final ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicBoolean running = new AtomicBoolean();
    private final Histogram latency = new Histogram(TimeUnit.MINUTES.toMicros(5), 3);
    private final List<Instant> ackTimes = Collections.synchronizedList(new ArrayList<>());
    private final AtomicLong sent = new AtomicLong();
    private final AtomicLong acked = new AtomicLong();
    private final AtomicLong errors = new AtomicLong();
    private final AtomicLong unknown = new AtomicLong();
    private Thread scheduler;

    public CanaryWriter(HikariDataSource ds, Ledger ledger, String writerName, int ratePerSecond) {
        this.ds = ds;
        this.ledger = ledger;
        this.writerName = writerName;
        this.ratePerSecond = ratePerSecond;
    }

    public void start() {
        running.set(true);
        long intervalNanos = 1_000_000_000L / ratePerSecond;
        scheduler = Thread.ofPlatform().name("canary-scheduler").start(() -> {
            long next = System.nanoTime();
            while (running.get()) {
                long scheduled = next;
                exec.submit(() -> writeOne(scheduled));
                next += intervalNanos;
                long sleep = next - System.nanoTime();
                if (sleep > 0) {
                    try {
                        TimeUnit.NANOSECONDS.sleep(sleep);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        });
    }

    private void writeOne(long scheduledNanos) {
        String op = UUID.randomUUID().toString();
        Instant clientTs = Instant.now();
        ledger.intent(op, Map.of("writer", writerName));
        sent.incrementAndGet();
        Connection c;
        try {
            c = ds.getConnection();
        } catch (SQLException e) {
            // The statement never left the client, so it cannot have been applied.
            errors.incrementAndGet();
            ledger.outcome(op, Ledger.Outcome.ERROR, "no connection: " + e.getMessage());
            return;
        }
        // The outcome is recorded only after the connection is back in the pool, so time spent
        // waiting for the ledger never holds a database connection.
        boolean committed = false;
        SQLException failure = null;
        long commitNanos = 0;
        try (c; PreparedStatement ps = c.prepareStatement(
                "insert into " + TABLE + " (op_id, writer, client_ts) values (?::uuid, ?, ?)")) {
            ps.setString(1, op);
            ps.setString(2, writerName);
            ps.setTimestamp(3, Timestamp.from(clientTs));
            ps.executeUpdate();
            committed = true;
            commitNanos = System.nanoTime();
        } catch (SQLException e) {
            // A failure while returning the connection after a successful commit leaves the commit valid.
            failure = committed ? null : e;
        }
        if (committed) {
            ackTimes.add(Instant.now());
            latency.recordValue(Math.max(1, (commitNanos - scheduledNanos) / 1000));
            ledger.outcome(op, Ledger.Outcome.ACK, null);
            acked.incrementAndGet();
        } else if (definitelyNotApplied(failure)) {
            errors.incrementAndGet();
            ledger.outcome(op, Ledger.Outcome.ERROR, failure.getSQLState() + " " + failure.getMessage());
        } else {
            unknown.incrementAndGet();
            ledger.outcome(op, Ledger.Outcome.UNKNOWN, failure.getSQLState() + " " + failure.getMessage());
        }
    }

    /**
     * Errors the server raised before or instead of committing (constraint, read-only standby,
     * authorization). Connection-level failures may hide a commit and are therefore UNKNOWN.
     */
    static boolean definitelyNotApplied(SQLException e) {
        if (e instanceof SQLTransientConnectionException) {
            return true;
        }
        String state = e.getSQLState();
        if (state == null) {
            return false;
        }
        return state.startsWith("23") || state.startsWith("25") || state.startsWith("28") || state.startsWith("42");
    }

    public void stop() {
        running.set(false);
        if (scheduler != null) {
            scheduler.interrupt();
            try {
                scheduler.join(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        exec.shutdown();
        try {
            exec.awaitTermination(60, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Commit acknowledgement times observed so far, in no particular order. */
    public List<Instant> ackTimes() {
        synchronized (ackTimes) {
            return new ArrayList<>(ackTimes);
        }
    }

    /** Longest interval between two consecutive acknowledged writes: the client-observed outage. */
    public Duration longestAckGap(Instant from) {
        List<Instant> times;
        synchronized (ackTimes) {
            times = new ArrayList<>(ackTimes);
        }
        Collections.sort(times);
        Duration max = Duration.ZERO;
        Instant prev = from;
        for (Instant t : times) {
            if (t.isBefore(from)) {
                continue;
            }
            Duration d = Duration.between(prev, t);
            if (d.compareTo(max) > 0) {
                max = d;
            }
            prev = t;
        }
        return max;
    }

    public Map<String, Object> stats() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("rate_per_s", ratePerSecond);
        m.put("sent", sent.get());
        m.put("acked", acked.get());
        m.put("errors", errors.get());
        m.put("unknown", unknown.get());
        m.put("latency_p50_ms", latency.getValueAtPercentile(50) / 1000.0);
        m.put("latency_p99_ms", latency.getValueAtPercentile(99) / 1000.0);
        m.put("latency_max_ms", latency.getMaxValue() / 1000.0);
        return m;
    }

    @Override
    public void close() {
        stop();
    }
}
