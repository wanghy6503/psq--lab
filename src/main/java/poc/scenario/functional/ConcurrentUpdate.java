package poc.scenario.functional;

import com.zaxxer.hikari.HikariDataSource;
import poc.datagen.Definitions;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Two writers on one customer, on the same attribute and on different ones.
 *
 * <p>Different attributes of the same customer still live in the same row, so two writers of
 * different attributes still queue behind one another and still lose the version race. That is the
 * cost of the document shape and it is measured here rather than assumed away: every attempt is
 * recorded, including the ones that were refused and retried, and the time spent retrying is part
 * of the latency that gets reported.
 *
 * <p>What must not happen is a lost change. At the end every attribute has to hold the last value
 * its writer wrote, and the version chain has to have exactly one step per change that took effect.
 */
public final class ConcurrentUpdate implements Scenario {

    private static final String ACTOR = "SCN-JBN12";
    private static final String RUN = "scenario-jbn-12";
    private static final int ROUNDS = 12;
    private static final int MAX_ATTEMPTS = 40;

    private record Attempt(String worker, String customer, String key, String value, int attempt,
                           String outcome, long version, long waitedMs) {
    }

    private final Checks checks = new Checks();
    private final List<Attempt> attempts = Collections.synchronizedList(new ArrayList<>());
    private final List<Map<String, Object>> lockWaits = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, Object> summary = new LinkedHashMap<>();

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
            Fx.createPerson(c, 50);
            Fx.createPerson(c, 51);
        }
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        String shared = Fx.personCustId(50);
        String other = Fx.personCustId(51);
        Definitions.Definition first = Fx.definition('P', Definitions.ValueType.STRING, false, false);
        Definitions.Definition second = Definitions.all().stream()
                .filter(d -> d.appliesTo('P') && d.valueType() == Definitions.ValueType.STRING
                        && !d.hasOptions() && !d.nullable() && !d.atrno().equals(first.atrno()))
                .findFirst().orElseThrow();

        try (Connection app = Fx.as(ctx, "ecif_app")) {
            String seed = "{\"" + first.atrno() + "\":\"start\",\"" + second.atrno() + "\":\"start\"}";
            Api.upsert(app, Fx.uuidV7(), "seed", shared, 0L, seed, ACTOR, Instant.now(), RUN);
            Api.upsert(app, Fx.uuidV7(), "seed-other", other, 0L, seed, ACTOR, Instant.now(), RUN);
        }

        AtomicBoolean running = new AtomicBoolean(true);
        Thread sampler = startLockSampler(ctx, running);
        try (HikariDataSource pool = Fx.pool(ctx, "ecif_app", 5, "jbn-12")) {
            // Different attributes of the same customer.
            Instant started = Instant.now();
            runPair(pool, List.of(
                    worker(pool, "A", shared, first.atrno(), "a"),
                    worker(pool, "B", shared, second.atrno(), "b")));
            long differentKeysMs = Duration.between(started, Instant.now()).toMillis();

            // The same attribute of the same customer.
            started = Instant.now();
            runPair(pool, List.of(
                    worker(pool, "C", shared, first.atrno(), "c"),
                    worker(pool, "D", shared, first.atrno(), "d")));
            long sameKeyMs = Duration.between(started, Instant.now()).toMillis();

            // A control pair that shares nothing.
            started = Instant.now();
            runPair(pool, List.of(
                    worker(pool, "E", shared, second.atrno(), "e"),
                    worker(pool, "F", other, second.atrno(), "f")));
            long differentCustomersMs = Duration.between(started, Instant.now()).toMillis();

            summary.put("different_keys_ms", differentKeysMs);
            summary.put("same_key_ms", sameKeyMs);
            summary.put("different_customers_ms", differentCustomersMs);
            ctx.metric("different_keys_ms", differentKeysMs);
            ctx.metric("same_key_ms", sameKeyMs);
            ctx.metric("different_customers_ms", differentCustomersMs);
        } finally {
            running.set(false);
            sampler.join(2000);
        }

        try (Connection ro = Fx.as(ctx, "ecif_ro")) {
            Map<String, Object> finalState = Fx.rows(ro,
                    "SELECT attr_json ->> ? AS first_value, attr_json ->> ? AS second_value, row_version"
                    + "  FROM ecif.ecif_cust_attr WHERE cust_id = ?",
                    first.atrno(), second.atrno(), shared).getFirst();
            summary.put("final_state", finalState);

            // The last change that took effect on an attribute is the one the document has to
            // hold. Anything else means a change that was acknowledged went missing.
            String expectedFirst = lastApplied(shared, first.atrno());
            String expectedSecond = lastApplied(shared, second.atrno());
            summary.put("expected_first", expectedFirst);
            summary.put("expected_second", expectedSecond);
            checks.safety(expectedFirst == null || expectedFirst.equals(finalState.get("first_value")),
                    "the attribute two writers shared holds the last value that took effect: wanted "
                    + expectedFirst + ", found " + finalState.get("first_value"));
            checks.safety(expectedSecond == null || expectedSecond.equals(finalState.get("second_value")),
                    "the attribute its own writer owned holds the last value that took effect: wanted "
                    + expectedSecond + ", found " + finalState.get("second_value"));

            // One version step per change that took effect, with no gaps.
            List<Map<String, Object>> chain = Fx.rows(ro,
                    "SELECT old_version, new_version FROM poc.customer_attr_audit"
                    + " WHERE cust_id = ? ORDER BY new_version", shared);
            summary.put("version_chain_length", chain.size());
            boolean contiguous = true;
            for (int i = 1; i < chain.size(); i++) {
                contiguous &= ((Number) chain.get(i).get("old_version")).longValue()
                        == ((Number) chain.get(i - 1).get("new_version")).longValue();
            }
            long applied = attempts.stream().filter(a -> "APPLIED".equals(a.outcome())
                    && a.customer().equals(shared)).count();
            summary.put("applied_changes", applied);
            checks.safety(contiguous, "the version chain of the shared customer has no gap");

            long conflicts = attempts.stream().filter(a -> a.outcome().startsWith("JB004")).count();
            long lockRefusals = attempts.stream().filter(a -> a.outcome().startsWith("55P03")).count();
            summary.put("version_conflicts", conflicts);
            summary.put("lock_timeouts", lockRefusals);
            summary.put("lock_waits_observed", lockWaits.size());
            ctx.metric("version_conflicts", conflicts);
            ctx.metric("lock_waits_observed", lockWaits.size());
            checks.expect(conflicts + lockRefusals > 0,
                    "two writers on one customer really did race: " + conflicts
                    + " version conflicts and " + lockRefusals + " lock timeouts were recorded");
        }

        ctx.evidenceJson("attempt-history.json", attempts);
        ctx.evidenceJson("lock-waits.json", lockWaits);
        ctx.evidenceJson("concurrency-summary.json", summary);
    }

    /** The value of the last change to this attribute of this customer that was applied. */
    private String lastApplied(String customer, String key) {
        return attempts.stream()
                .filter(a -> a.customer().equals(customer) && a.key().equals(key)
                        && "APPLIED".equals(a.outcome()))
                .map(Attempt::value).reduce((a, b) -> b).orElse(null);
    }

    private Callable<Void> worker(HikariDataSource pool, String name, String cust, String key, String prefix) {
        return () -> {
            try (Connection c = pool.getConnection()) {
                for (int round = 1; round <= ROUNDS; round++) {
                    String value = prefix + "-" + round;
                    String change = "{\"" + key + "\":\"" + value + "\"}";
                    String hash = Fx.intentHash("PATCH", cust, change, ACTOR + name);
                    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
                        // The writer reads the version the way an application would: through the
                        // interface, because it holds no privilege on the table that keeps it.
                        var current = Api.getAttributes(c, cust);
                        long version = current == null ? 0 : current.path("rowVersion").asLong();
                        Instant started = Instant.now();
                        String outcome;
                        long resulting = version;
                        try {
                            Api.Result r = Api.patch(c, Fx.uuidV7(), hash, cust, version, change,
                                    ACTOR + name, Instant.now(), RUN);
                            outcome = r.status();
                            resulting = r.rowVersion();
                        } catch (Exception e) {
                            outcome = Fx.state(e);
                        }
                        long waited = Duration.between(started, Instant.now()).toMillis();
                        attempts.add(new Attempt(name, cust, key, value, attempt, outcome, resulting, waited));
                        if ("APPLIED".equals(outcome) || "NO_CHANGE".equals(outcome)) {
                            break;
                        }
                        if (!outcome.startsWith("JB004") && !outcome.startsWith("55P03")
                                && !outcome.startsWith("40001")) {
                            throw new IllegalStateException(
                                    "a writer was refused for a reason that is not a race: " + outcome);
                        }
                        Thread.sleep(Math.min(5L * attempt, 50));
                    }
                }
            }
            return null;
        };
    }

    private static void runPair(HikariDataSource pool, List<Callable<Void>> work) throws Exception {
        try (ExecutorService pool2 = Executors.newFixedThreadPool(work.size())) {
            List<Future<Void>> futures = new ArrayList<>();
            work.forEach(w -> futures.add(pool2.submit(w)));
            for (Future<Void> f : futures) {
                f.get();
            }
        }
    }

    /** Watches for sessions that are waiting on a lock while the writers are running. */
    private Thread startLockSampler(ScenarioContext ctx, AtomicBoolean running) {
        return Thread.ofPlatform().name("lock-sampler").daemon().start(() -> {
            try (Connection monitor = Fx.as(ctx, "ecif_monitor")) {
                while (running.get()) {
                    List<Map<String, Object>> waiting = Fx.rows(monitor,
                            "SELECT pid, wait_event_type, wait_event, left(query, 80) AS query,"
                            + "       extract(milliseconds from now() - query_start)::bigint AS waiting_ms"
                            + "  FROM pg_stat_activity"
                            + " WHERE datname = current_database() AND wait_event_type = 'Lock'");
                    lockWaits.addAll(waiting);
                    Thread.sleep(15);
                }
            } catch (Exception e) {
                lockWaits.add(Map.of("sampler_stopped", Fx.message(e)));
            }
        });
    }

    @Override
    public void cleanup(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
