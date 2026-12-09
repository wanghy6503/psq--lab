package poc.scenario.functional;

import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.sql.Connection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One business change touches five tables: the customer's base row, the document of attributes, the
 * authoritative version, the trail entry and the receipt, with a simulated notification alongside
 * them. Either all of it happens or none of it does.
 *
 * <p>The transaction is broken at each step in turn and the state is compared against the snapshot
 * taken before it started. A design where any one of those writes could commit on its own would
 * show up here as a row left behind after a failure.
 *
 * <p>The change runs under a role that can both write tables and call the interface, because the
 * question being asked is about the transaction boundary rather than about privileges.
 */
public final class AtomicChange implements Scenario {

    private static final String ACTOR = "SCN-TXN01";
    private static final String RUN = "scenario-txn-01";

    private final Checks checks = new Checks();
    private final List<Map<String, Object>> journal = new ArrayList<>();
    private final Map<String, Object> report = new LinkedHashMap<>();

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
        }
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        String custId = Fx.personCustId(80);
        String pid = Fx.personId(80);
        String document = Fx.document(Fx.sampleDocument('P'));

        String webhook;
        try (Connection ro = Fx.as(ctx, "ecif_ro")) {
            webhook = Fx.scalarText(ro, "SELECT webhook_id FROM poc.webhook_registry ORDER BY 1 LIMIT 1");
        }
        report.put("notification_target", webhook);

        Map<String, Object> start = snapshot(ctx, custId);
        report.put("before_everything", start);

        for (int breakAfter = 1; breakAfter <= 4; breakAfter++) {
            Map<String, Object> before = snapshot(ctx, custId);
            UUID id = Fx.uuidV7();
            String outcome = attempt(ctx, custId, pid, document, webhook, id, breakAfter);
            Map<String, Object> after = snapshot(ctx, custId);

            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("broken_after_step", breakAfter);
            entry.put("step_name", STEPS[breakAfter - 1]);
            entry.put("request", id.toString());
            entry.put("outcome", outcome);
            entry.put("before", before);
            entry.put("after", after);
            journal.add(entry);

            checks.safety(before.equals(after),
                    "breaking the change after " + STEPS[breakAfter - 1]
                    + " leaves every table exactly as it was");
        }

        // The same change, carried through.
        UUID id = Fx.uuidV7();
        String outcome = attempt(ctx, custId, pid, document, webhook, id, 0);
        Map<String, Object> after = snapshot(ctx, custId);
        report.put("successful_change", Map.of("request", id.toString(), "outcome", outcome,
                "after", after));
        checks.expect("committed".equals(outcome), "the change commits when nothing breaks: " + outcome);
        checks.expect(((Number) after.get("base_rows")).intValue() == 1
                        && ((Number) after.get("attribute_rows")).intValue() == 1
                        && ((Number) after.get("registry_rows")).intValue() == 1
                        && ((Number) after.get("audit_rows")).intValue() == 1
                        && ((Number) after.get("receipts")).intValue() == 1
                        && ((Number) after.get("events")).intValue() == 1,
                "every table the change touches moved together: " + after);

        try (Connection ro = Fx.as(ctx, "ecif_ro")) {
            long effects = Fx.scalarLong(ro,
                    "SELECT count(*) FROM poc.customer_attr_audit WHERE request_id = ?", id);
            checks.safety(effects == 1, "the request left exactly one effect");

            // A trail entry written while loading data is not a record of a client request and must
            // not be able to pass for one.
            Map<String, Object> seeded = Fx.rows(ro,
                    "SELECT count(*) AS seed_entries,"
                    + "       count(*) FILTER (WHERE request_id IS NOT NULL) AS seed_with_a_request,"
                    + "       (SELECT count(*) FROM poc.operation_receipt o"
                    + "         JOIN poc.customer_attr_audit a ON a.request_id = o.request_id"
                    + "        WHERE a.origin = 'SEED') AS seed_with_a_receipt"
                    + "  FROM poc.customer_attr_audit WHERE origin = 'SEED'").getFirst();
            report.put("seeded_trail", seeded);
            checks.safety(((Number) seeded.get("seed_with_a_request")).intValue() == 0
                            && ((Number) seeded.get("seed_with_a_receipt")).intValue() == 0,
                    "no trail entry written while loading data carries a request or a receipt");

            // The chain of versions for this customer has no gap.
            List<Map<String, Object>> chain = Fx.rows(ro,
                    "SELECT old_version, new_version, origin FROM poc.customer_attr_audit"
                    + " WHERE cust_id = ? ORDER BY new_version", custId);
            report.put("version_chain", chain);
            checks.expect(chain.size() == 1
                            && ((Number) chain.getFirst().get("old_version")).intValue() == 0
                            && ((Number) chain.getFirst().get("new_version")).intValue() == 1,
                    "the chain of versions starts where it should and has one step");
        }

        ctx.evidenceJson("transaction-journal.json", journal);
        ctx.evidenceJson("atomicity-report.json", report);
        ctx.metric("break_points_tested", journal.size());
    }

    private static final String[] STEPS = {
            "the base row was written",
            "the customer was registered",
            "the attributes, the trail entry and the receipt were written",
            "the notification was written"};

    /** Runs the change, stopping after the given step; step 0 means carry it through. */
    private String attempt(ScenarioContext ctx, String custId, String pid, String document,
                           String webhook, UUID id, int breakAfter) throws Exception {
        try (Connection c = Fx.as(ctx, "postgres")) {
            c.setAutoCommit(false);
            try {
                Fx.update(c, "INSERT INTO ecif.db_cifpsn_dds (db_cifpsn_pidno, db_cifpsn_name)"
                        + " VALUES (?, ?)", pid, "atomic fixture");
                if (breakAfter == 1) {
                    throw new IllegalStateException("stopped after " + STEPS[0]);
                }
                Fx.update(c, "INSERT INTO poc.customer_registry (cust_id, cust_kind, person_id, attr_version)"
                        + " VALUES (?, 'P', ?, 0)", custId, pid);
                if (breakAfter == 2) {
                    throw new IllegalStateException("stopped after " + STEPS[1]);
                }
                Api.upsert(c, id, Fx.intentHash("UPSERT", custId, document, ACTOR), custId, 0L,
                        document, ACTOR, Instant.now(), RUN);
                if (breakAfter == 3) {
                    throw new IllegalStateException("stopped after " + STEPS[2]);
                }
                Fx.update(c, "INSERT INTO poc.webhook_event"
                        + " (event_id, created_at, webhook_id, cust_id, atrno, event_type, payload,"
                        + "  filter_match, send_status, retry_count)"
                        + " VALUES (?, now(), ?, ?, ?, 'ATTR_SET', ?::jsonb, 'Y', 'FIXTURE', 0)",
                        id.toString(), webhook, custId, "1016", "{\"source\":\"atomic fixture\"}");
                if (breakAfter == 4) {
                    throw new IllegalStateException("stopped after " + STEPS[3]);
                }
                c.commit();
                return "committed";
            } catch (Exception e) {
                c.rollback();
                return "rolled back: " + Fx.abbreviate(Fx.message(e));
            }
        }
    }

    private static Map<String, Object> snapshot(ScenarioContext ctx, String custId) throws Exception {
        try (Connection ro = Fx.as(ctx, "ecif_ro")) {
            return Fx.rows(ro,
                    "SELECT (SELECT count(*) FROM ecif.db_cifpsn_dds WHERE 'P:' || db_cifpsn_pidno = ?) AS base_rows,"
                    + "   (SELECT count(*) FROM poc.customer_registry WHERE cust_id = ?) AS registry_rows,"
                    + "   (SELECT count(*) FROM ecif.ecif_cust_attr WHERE cust_id = ?) AS attribute_rows,"
                    + "   (SELECT count(*) FROM poc.customer_attr_audit WHERE cust_id = ?) AS audit_rows,"
                    + "   (SELECT count(*) FROM poc.operation_receipt WHERE cust_id = ?) AS receipts,"
                    + "   (SELECT count(*) FROM poc.webhook_event WHERE cust_id = ?) AS events",
                    custId, custId, custId, custId, custId, custId).getFirst();
        }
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
