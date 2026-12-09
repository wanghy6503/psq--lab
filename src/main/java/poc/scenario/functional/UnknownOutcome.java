package poc.scenario.functional;

import poc.infra.Http;
import poc.infra.Pki;
import poc.ledger.Ledger;
import poc.ledger.Reconciliation;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.nio.file.Path;
import java.sql.Connection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Three ways a caller can be left not knowing whether its change happened, and how each is settled.
 *
 * <p>The connection is cut while the change is still open; the change commits but the caller treats
 * the reply as lost; and the change commits but the caller is stopped before its own record of the
 * acknowledgement is safely written. In all three the caller records the outcome as unknown,
 * because an exception on a connection says nothing about what the server did with the
 * transaction.
 *
 * <p>Settling them is a question put to a primary that is known to be the only one: for each
 * request, is there a receipt. The two sets are then compared, and every difference between what
 * the caller believes and what the database holds has to have one of those answers.
 *
 * <p>The first case is a real connection failure. The other two are failures on the caller's side
 * of the wire and are simulated there; the database genuinely committed in both, which is exactly
 * the situation that makes an exception a bad guide.
 */
public final class UnknownOutcome implements Scenario {

    private static final String ACTOR = "SCN-TXN03";
    private static final String RUN = "scenario-txn-03";

    private final Checks checks = new Checks();
    private final List<Map<String, Object>> timeline = new ArrayList<>();
    private final Map<String, Object> report = new LinkedHashMap<>();
    private Path ledgerFile;

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
            for (int i = 120; i <= 122; i++) {
                Fx.createPerson(c, i);
            }
        }
        ledgerFile = ctx.home().work("ledgers/" + RUN + "-" + System.currentTimeMillis() + ".jsonl");
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        String document = Fx.document(Fx.sampleDocument('P'));
        Map<String, UUID> requests = new LinkedHashMap<>();

        try (Ledger ledger = new Ledger(ledgerFile)) {
            requests.put("cut while the change was still open", cutBeforeCommit(ctx, ledger, 120, document));
            requests.put("committed, reply treated as lost", replyLost(ctx, ledger, 121, document));
            requests.put("committed, caller stopped before its own record was safe",
                    ackNotDurable(ctx, ledger, 122, document));
        }

        report.put("ledger_file", ledgerFile.toString());
        report.put("ledger_sha256", Ledger.sha256(ledgerFile));
        report.put("requests", requests.entrySet().stream()
                .collect(LinkedHashMap::new, (m, e) -> m.put(e.getKey(), e.getValue().toString()), Map::putAll));

        // The question is only meaningful against a primary that is known to be the only one.
        Http http = new Http(Pki.caFile());
        var patroni = new poc.infra.Patroni(http, Fx.hosts(ctx));
        List<poc.infra.Patroni.Member> members = patroni.members();
        long leaders = members.stream().filter(poc.infra.Patroni.Member::isLeader).count();
        report.put("cluster_members", members.stream().map(m -> Map.of("name", m.name(),
                "role", m.role(), "state", m.state())).toList());
        report.put("leaders", leaders);
        checks.safety(leaders == 1,
                "the question was put to a primary that is the only one: " + leaders + " found");
        report.put("failover_during_this_scenario", "none: the outcomes here come from the caller's"
                + " side of the connection, so no node was stopped and no new primary was elected");

        Ledger.Summary summary = Ledger.read(ledgerFile);
        Set<String> inDatabase = new HashSet<>();
        Map<String, String> resolution = new LinkedHashMap<>();
        try (Connection ro = Fx.as(ctx, "ecif_ro")) {
            for (Map.Entry<String, UUID> request : requests.entrySet()) {
                String id = request.getValue().toString();
                Map<String, Object> receipt = Fx.rows(ro,
                        "SELECT outcome, result_version, request_hash FROM poc.operation_receipt"
                        + " WHERE request_id = ?", request.getValue()).stream().findFirst().orElse(null);
                long effects = Fx.scalarLong(ro,
                        "SELECT count(*) FROM poc.customer_attr_audit WHERE request_id = ?", request.getValue());
                if (receipt != null) {
                    inDatabase.add(id);
                }
                resolution.put(request.getKey(), receipt != null
                        ? "committed: a receipt is present and " + effects + " change was recorded"
                        : "not committed: there is no receipt and " + effects + " changes were recorded");
                checks.safety(effects <= 1,
                        "the request that was " + request.getKey() + " left at most one effect: " + effects);
                checks.safety(receipt != null || effects == 0,
                        "a request with no receipt left no change either");
            }

            Reconciliation reconciliation = Reconciliation.of(summary, inDatabase);
            report.put("reconciliation", reconciliation.toMap());
            report.put("resolution", resolution);
            checks.safety(reconciliation.lost().isEmpty(),
                    "no change the caller was told had succeeded is missing from the database: "
                    + reconciliation.lost());
            checks.safety(reconciliation.phantom() == 0,
                    "the database holds no change the caller never asked for");
            int unresolved = summary.unknown().size()
                    - reconciliation.unknownCommitted() - reconciliation.unknownAbsent();
            report.put("unknowns_left_open", unresolved);
            checks.safety(unresolved == 0,
                    "every outcome the caller could not determine was settled one way or the other");
            checks.expect(summary.unknown().size() >= 3,
                    "all three ways of not knowing were exercised: " + summary.unknown().size());
            ctx.metric("unknown_outcomes", summary.unknown().size());
            ctx.metric("unknown_committed", reconciliation.unknownCommitted());
            ctx.metric("unknown_absent", reconciliation.unknownAbsent());
        }

        ctx.evidenceJson("fault-timeline.json", timeline);
        ctx.evidenceJson("unknown-resolution.json", report);
        ctx.evidence("client-journal.jsonl", java.nio.file.Files.readString(ledgerFile));
    }

    /** The connection is cut while the change is open, so the server never sees a commit. */
    private UUID cutBeforeCommit(ScenarioContext ctx, Ledger ledger, int customer, String document)
            throws Exception {
        String cust = Fx.personCustId(customer);
        UUID id = Fx.uuidV7();
        ledger.intent(id.toString(), Map.of("operation", "UPSERT", "cust_id", cust,
                "request_hash", Fx.intentHash("UPSERT", cust, document, ACTOR)));
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("case", "cut while the change was still open");
        entry.put("request", id.toString());
        try (Connection app = Fx.as(ctx, "ecif_app"); Connection su = Fx.as(ctx, "postgres")) {
            app.setAutoCommit(false);
            long pid = Fx.scalarLong(app, "SELECT pg_backend_pid()");
            entry.put("session", pid);
            Api.upsert(app, id, Fx.intentHash("UPSERT", cust, document, ACTOR), cust, 0L,
                    document, ACTOR, Instant.now(), RUN);
            entry.put("change_written_at", Instant.now().toString());
            Fx.scalar(su, "SELECT pg_terminate_backend(?)", pid);
            entry.put("connection_cut_at", Instant.now().toString());
            String outcome = Fx.attempt(app::commit);
            entry.put("what_the_caller_saw", outcome);
            ledger.outcome(id.toString(), Ledger.Outcome.UNKNOWN, outcome);
        } catch (Exception e) {
            entry.put("what_the_caller_saw", Fx.state(e) + " " + Fx.abbreviate(Fx.message(e)));
            ledger.outcome(id.toString(), Ledger.Outcome.UNKNOWN, Fx.message(e));
        }
        entry.put("why_unknown", "an exception on a cut connection does not say whether the server"
                + " committed, so the caller may not assume it did not");
        timeline.add(entry);
        return id;
    }

    /** The change commits and the caller treats the reply as never having arrived. */
    private UUID replyLost(ScenarioContext ctx, Ledger ledger, int customer, String document)
            throws Exception {
        String cust = Fx.personCustId(customer);
        UUID id = Fx.uuidV7();
        ledger.intent(id.toString(), Map.of("operation", "UPSERT", "cust_id", cust,
                "request_hash", Fx.intentHash("UPSERT", cust, document, ACTOR)));
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("case", "committed, reply treated as lost");
        entry.put("request", id.toString());
        try (Connection app = Fx.as(ctx, "ecif_app")) {
            app.setAutoCommit(false);
            Api.upsert(app, id, Fx.intentHash("UPSERT", cust, document, ACTOR), cust, 0L,
                    document, ACTOR, Instant.now(), RUN);
            app.commit();
            entry.put("committed_at", Instant.now().toString());
        }
        ledger.outcome(id.toString(), Ledger.Outcome.UNKNOWN,
                "the reply was discarded before it could be read");
        entry.put("simulated_on", "the caller's side of the connection; the database genuinely committed");
        entry.put("why_unknown", "a caller that never reads the reply is in the same position as one"
                + " whose reply was lost in the network");
        timeline.add(entry);
        return id;
    }

    /** The change commits but the caller stops before its own record is safely written. */
    private UUID ackNotDurable(ScenarioContext ctx, Ledger ledger, int customer, String document)
            throws Exception {
        String cust = Fx.personCustId(customer);
        UUID id = Fx.uuidV7();
        ledger.intent(id.toString(), Map.of("operation", "UPSERT", "cust_id", cust,
                "request_hash", Fx.intentHash("UPSERT", cust, document, ACTOR)));
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("case", "committed, caller stopped before its own record was safe");
        entry.put("request", id.toString());
        try (Connection app = Fx.as(ctx, "ecif_app")) {
            Api.upsert(app, id, Fx.intentHash("UPSERT", cust, document, ACTOR), cust, 0L,
                    document, ACTOR, Instant.now(), RUN);
            entry.put("committed_at", Instant.now().toString());
        }
        // No acknowledgement is written at all: on restart the intent is all there is, which the
        // ledger reports as an outcome that was never settled.
        ledger.outcome(id.toString(), Ledger.Outcome.UNKNOWN,
                "the caller stopped before recording that the change had succeeded");
        entry.put("simulated_on", "the caller's side; nothing was recorded after the change committed");
        entry.put("why_unknown", "an intent with no outcome beside it cannot be told from a change"
                + " that never reached the database");
        timeline.add(entry);
        return id;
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
