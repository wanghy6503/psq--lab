package poc.scenario.functional;

import com.zaxxer.hikari.HikariDataSource;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.sql.Connection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * A request that is sent more than once has to take effect once.
 *
 * <p>Several senders release the same request at the same moment, then it is sent again after it
 * has clearly succeeded. Every sender has to come back with the same answer, and the trail has to
 * show one entry and one version step for the whole set.
 *
 * <p>The last part changes the content behind an identifier that has already been used. That is a
 * different piece of business wearing a used name and has to be refused as such. A refusal that
 * came from a key clash in a table instead would look the same to a caller and mean something
 * else, so the state code is checked, not merely the failure.
 */
public final class IdempotentResend implements Scenario {

    private static final String ACTOR = "SCN-TXN02";
    private static final String RUN = "scenario-txn-02";
    private static final int SENDERS = 6;

    private final Checks checks = new Checks();
    private final List<String> answers = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, Object> report = new LinkedHashMap<>();

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
            Fx.createPerson(c, 90);
        }
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        String cust = Fx.personCustId(90);
        String document = Fx.document(Fx.sampleDocument('P'));
        UUID id = Fx.uuidV7();
        String hash = Fx.intentHash("UPSERT", cust, document, ACTOR);
        report.put("request", id.toString());
        report.put("intent_hash", hash);

        CyclicBarrier release = new CyclicBarrier(SENDERS);
        try (HikariDataSource pool = Fx.pool(ctx, "ecif_app", SENDERS + 1, "txn-02")) {
            List<Callable<String>> senders = new ArrayList<>();
            for (int i = 0; i < SENDERS; i++) {
                senders.add(() -> {
                    try (Connection c = pool.getConnection()) {
                        release.await();
                        String answer = Fx.attempt(() -> {
                            Api.Result r = Api.upsert(c, id, hash, cust, 0L, document, ACTOR,
                                    Instant.parse("2026-12-01T00:00:00Z"), RUN);
                            answers.add(r.raw().toString());
                        });
                        return answer;
                    }
                });
            }
            try (ExecutorService workers = Executors.newFixedThreadPool(SENDERS)) {
                List<Future<String>> futures = new ArrayList<>();
                senders.forEach(s -> futures.add(workers.submit(s)));
                List<String> outcomes = new ArrayList<>();
                for (Future<String> f : futures) {
                    outcomes.add(f.get());
                }
                report.put("concurrent_outcomes", outcomes);
                checks.expect(outcomes.stream().allMatch("OK"::equals),
                        "every sender of the same request got an answer rather than an error: " + outcomes);
            }
        }

        Set<String> distinct = new LinkedHashSet<>(answers);
        report.put("distinct_answers", distinct);
        checks.safety(distinct.size() == 1,
                "every sender of the same request got the same answer: " + distinct.size() + " different ones");

        try (Connection app = Fx.as(ctx, "ecif_app"); Connection ro = Fx.as(ctx, "ecif_ro")) {
            // Sent again, well after it succeeded.
            Api.Result later = Api.upsert(app, id, hash, cust, 0L, document, ACTOR,
                    Instant.parse("2026-12-01T00:00:00Z"), RUN);
            report.put("answer_when_sent_again", later.raw());
            checks.safety(distinct.contains(later.raw().toString()),
                    "sending it again long afterwards returns the same answer");

            Map<String, Object> effects = Fx.rows(ro,
                    "SELECT (SELECT count(*) FROM poc.customer_attr_audit WHERE request_id = ?) AS audit_rows,"
                    + "   (SELECT count(*) FROM poc.operation_receipt WHERE request_id = ?) AS receipts,"
                    + "   (SELECT attr_version FROM poc.customer_registry WHERE cust_id = ?) AS version,"
                    + "   (SELECT result_hash FROM poc.operation_receipt WHERE request_id = ?) AS result_hash,"
                    + "   (SELECT request_hash FROM poc.operation_receipt WHERE request_id = ?) AS request_hash",
                    id, id, cust, id, id).getFirst();
            report.put("effects", effects);
            checks.safety(((Number) effects.get("audit_rows")).intValue() == 1,
                    "the whole set of sends left one trail entry: " + effects.get("audit_rows"));
            checks.safety(((Number) effects.get("receipts")).intValue() == 1,
                    "the whole set of sends left one receipt: " + effects.get("receipts"));
            checks.safety(((Number) effects.get("version")).intValue() == 1,
                    "the version moved by one step for the whole set: " + effects.get("version"));
            checks.expect(hash.equals(effects.get("request_hash")),
                    "the receipt records the intent the request carried");

            // A used identifier with different content behind it.
            String otherDocument = "{\"" + poc.datagen.Definitions.RISK_GRADE + "\":\""
                    + poc.datagen.Definitions.byCode(poc.datagen.Definitions.RISK_GRADE).options().getLast() + "\"}";
            String reuse = Fx.attempt(() -> Api.upsert(app, id,
                    Fx.intentHash("UPSERT", cust, otherDocument, ACTOR), cust, null,
                    otherDocument, ACTOR, Instant.now(), RUN));
            report.put("used_identifier_with_other_content", reuse);
            checks.expect(reuse.startsWith("JB005"),
                    "a used identifier carrying different business is refused as such: " + reuse);
            checks.safety(!reuse.startsWith("23505"),
                    "the refusal is a decision about the request, not a key clash surfacing as one");

            Map<String, Object> unchanged = Fx.rows(ro,
                    "SELECT (SELECT count(*) FROM poc.customer_attr_audit WHERE request_id = ?) AS audit_rows,"
                    + "   (SELECT attr_version FROM poc.customer_registry WHERE cust_id = ?) AS version",
                    id, cust).getFirst();
            report.put("after_the_refusal", unchanged);
            checks.safety(((Number) unchanged.get("audit_rows")).intValue() == 1
                            && ((Number) unchanged.get("version")).intValue() == 1,
                    "the refused request changed nothing");
        }

        ctx.evidenceJson("idempotency-report.json", report);
        ctx.metric("senders", SENDERS);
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
