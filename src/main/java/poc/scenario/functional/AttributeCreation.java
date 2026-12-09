package poc.scenario.functional;

import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.sql.Connection;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Creating a customer's attributes has to leave the business row, its version, the audit entry and
 * the receipt either all present or all absent.
 *
 * <p>The visibility check is the part that matters: while the change is still open, a second
 * session must see none of it, and after the commit it must see all of it. A design that wrote the
 * audit entry or the receipt in its own transaction would pass every other check here and fail that
 * one.
 */
public final class AttributeCreation implements Scenario {

    private static final String ACTOR = "SCN-JBN01";
    private static final String RUN = "scenario-jbn-01";

    private final Checks checks = new Checks();
    private final Map<String, Object> journal = new LinkedHashMap<>();

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
            Fx.createPerson(c, 1);
            Fx.createPerson(c, 2);
            Fx.createCompany(c, 1);
        }
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        String person = Fx.personCustId(1);
        String empty = Fx.personCustId(2);
        String company = Fx.companyCustId(1);
        Instant now = Instant.now();

        try (Connection app = Fx.as(ctx, "ecif_app");
             Connection ro = Fx.as(ctx, "ecif_ro")) {

            Map<String, String> values = Fx.sampleDocument('P');
            String document = Fx.document(values);
            journal.put("document", document);

            UUID id = Fx.uuidV7();
            Api.Result created = Api.upsert(app, id, Fx.intentHash("UPSERT", person, document, ACTOR),
                    person, 0L, document, ACTOR, now, RUN);
            journal.put("create", created.raw());
            checks.expect(created.applied() && created.rowVersion() == 1,
                    "the first change to a customer produces version 1");

            long rows = Fx.scalarLong(ro, "SELECT count(*) FROM ecif.ecif_cust_attr WHERE cust_id = ?", person);
            checks.expect(rows == 1, "a customer has exactly one attribute row");
            String rootType = Fx.scalarText(ro,
                    "SELECT jsonb_typeof(attr_json) FROM ecif.ecif_cust_attr WHERE cust_id = ?", person);
            checks.expect("object".equals(rootType), "the stored document is an object");

            Map<String, Object> stored = Fx.rows(ro,
                    "SELECT a.attr_json::text AS doc, a.row_version, r.attr_version,"
                    + "       pg_column_size(a.attr_json) AS stored_bytes,"
                    + "       octet_length(a.attr_json::text) AS text_bytes"
                    + "  FROM ecif.ecif_cust_attr a JOIN poc.customer_registry r USING (cust_id)"
                    + " WHERE a.cust_id = ?", person).getFirst();
            journal.put("stored", stored);
            checks.expect(stored.get("row_version").equals(stored.get("attr_version")),
                    "the row version and the authoritative version agree");
            for (String code : values.keySet()) {
                checks.expect(((String) stored.get("doc")).contains("\"" + code + "\""),
                        "attribute " + code + " is present in the stored document");
            }

            Map<String, Object> trail = Fx.rows(ro,
                    "SELECT (SELECT count(*) FROM poc.customer_attr_audit"
                    + "         WHERE cust_id = ? AND origin = 'CLIENT') AS audit_rows,"
                    + "       (SELECT count(*) FROM poc.operation_receipt WHERE cust_id = ?) AS receipts,"
                    + "       (SELECT count(*) FROM poc.customer_attr_audit WHERE request_id = ?) AS audit_for_request,"
                    + "       (SELECT count(*) FROM poc.operation_receipt WHERE request_id = ?) AS receipt_for_request",
                    person, person, id, id).getFirst();
            journal.put("trail", trail);
            checks.expect(((Number) trail.get("audit_for_request")).intValue() == 1
                            && ((Number) trail.get("receipt_for_request")).intValue() == 1,
                    "the change left exactly one audit entry and one receipt, both naming the request");

            // An empty document is a state a customer can legitimately be in.
            Api.Result none = Api.upsert(app, Fx.uuidV7(), Fx.intentHash("UPSERT", empty, "{}", ACTOR),
                    empty, 0L, "{}", ACTOR, now, RUN);
            journal.put("empty_document", none.raw());
            String emptyRoot = Fx.scalarText(ro,
                    "SELECT attr_json::text FROM ecif.ecif_cust_attr WHERE cust_id = ?", empty);
            checks.expect(none.applied() && "{}".equals(emptyRoot),
                    "a customer with no attributes carries an empty object, not an absent row");

            // Refusals have to leave nothing behind at all.
            long beforeRows = Fx.scalarLong(ro, "SELECT count(*) FROM ecif.ecif_cust_attr WHERE cust_id = ?", company);
            long beforeReceipts = Fx.scalarLong(ro, "SELECT count(*) FROM poc.operation_receipt WHERE cust_id = ?", company);
            String unknown = Fx.attempt(() -> Api.upsert(app, Fx.uuidV7(), "h", company, 0L,
                    "{\"9999\":\"x\"}", ACTOR, now, RUN));
            String crossScope = Fx.attempt(() -> Api.upsert(app, Fx.uuidV7(), "h", company, 0L,
                    "{\"" + poc.datagen.Definitions.ANNUAL_INCOME + "\":1.00}", ACTOR, now, RUN));
            journal.put("unknown_definition", unknown);
            journal.put("attribute_outside_scope", crossScope);
            checks.expect(unknown.startsWith("JB006"), "an attribute that is not defined is refused: " + unknown);
            checks.expect(crossScope.startsWith("JB012"),
                    "an attribute this kind of customer cannot carry is refused: " + crossScope);
            long afterRows = Fx.scalarLong(ro, "SELECT count(*) FROM ecif.ecif_cust_attr WHERE cust_id = ?", company);
            long afterReceipts = Fx.scalarLong(ro, "SELECT count(*) FROM poc.operation_receipt WHERE cust_id = ?", company);
            checks.safety(beforeRows == afterRows && beforeReceipts == afterReceipts,
                    "a refused change leaves no attribute row and no receipt behind");

            // Visibility: nothing of an open change may be readable from another session.
            app.setAutoCommit(false);
            UUID openId = Fx.uuidV7();
            Api.upsert(app, openId, Fx.intentHash("UPSERT", company, "{}", ACTOR), company, 0L,
                    "{}", ACTOR, now, RUN);
            Map<String, Object> during = Fx.rows(ro,
                    "SELECT (SELECT count(*) FROM ecif.ecif_cust_attr WHERE cust_id = ?) AS attrs,"
                    + "       (SELECT count(*) FROM poc.operation_receipt WHERE request_id = ?) AS receipts,"
                    + "       (SELECT count(*) FROM poc.customer_attr_audit WHERE request_id = ?) AS audits",
                    company, openId, openId).getFirst();
            journal.put("visible_while_open", during);
            checks.safety(((Number) during.get("attrs")).intValue() == 0
                            && ((Number) during.get("receipts")).intValue() == 0
                            && ((Number) during.get("audits")).intValue() == 0,
                    "no part of an open change is visible to another session");
            app.commit();
            app.setAutoCommit(true);
            Map<String, Object> after = Fx.rows(ro,
                    "SELECT (SELECT count(*) FROM ecif.ecif_cust_attr WHERE cust_id = ?) AS attrs,"
                    + "       (SELECT count(*) FROM poc.operation_receipt WHERE request_id = ?) AS receipts,"
                    + "       (SELECT count(*) FROM poc.customer_attr_audit WHERE request_id = ?) AS audits",
                    company, openId, openId).getFirst();
            journal.put("visible_after_commit", after);
            checks.expect(((Number) after.get("attrs")).intValue() == 1
                            && ((Number) after.get("receipts")).intValue() == 1
                            && ((Number) after.get("audits")).intValue() == 1,
                    "every part of the change becomes visible together");

            // The same attributes in the shape that repeats its bookkeeping per value.
            compareShapes(ctx, person, values);
        }

        ctx.evidenceJson("insert-journal.json", journal);
    }

    /** Stores the same attributes in both document shapes and measures what each costs. */
    private void compareShapes(ScenarioContext ctx, String custId, Map<String, String> values) throws Exception {
        try (Connection loader = Fx.as(ctx, "ecif_loader")) {
            Map<String, String> envelope = new LinkedHashMap<>();
            values.forEach((code, value) -> envelope.put(code,
                    "{\"value\":" + value + ",\"definitionVersion\":1,"
                    + "\"updatedAt\":\"2026-12-01T00:00:00+00:00\",\"updatedBy\":\"" + ACTOR + "\"}"));
            Fx.update(loader, "INSERT INTO model_cmp.cust_attr_envelope"
                    + " (cust_id, attr_json, row_version, created_at, updated_at)"
                    + " VALUES (?, ?::jsonb, 1, now(), now())"
                    + " ON CONFLICT (cust_id) DO UPDATE SET attr_json = excluded.attr_json",
                    custId, Fx.document(envelope));
            Map<String, Object> sizes = Fx.rows(loader,
                    "SELECT (SELECT pg_column_size(attr_json) FROM ecif.ecif_cust_attr WHERE cust_id = ?) AS slim_bytes,"
                    + "     (SELECT pg_column_size(attr_json) FROM model_cmp.cust_attr_envelope WHERE cust_id = ?) AS envelope_bytes,"
                    + "     (SELECT octet_length(attr_json::text) FROM ecif.ecif_cust_attr WHERE cust_id = ?) AS slim_text_bytes,"
                    + "     (SELECT octet_length(attr_json::text) FROM model_cmp.cust_attr_envelope WHERE cust_id = ?) AS envelope_text_bytes",
                    custId, custId, custId, custId).getFirst();
            journal.put("document_shapes", sizes);
            ctx.metric("slim_bytes", sizes.get("slim_bytes"));
            ctx.metric("envelope_bytes", sizes.get("envelope_bytes"));
            long slim = ((Number) sizes.get("slim_bytes")).longValue();
            long env = ((Number) sizes.get("envelope_bytes")).longValue();
            checks.expect(env > slim,
                    "the shape that repeats its bookkeeping per value is the larger one: "
                    + env + " against " + slim + " bytes");

            List<Map<String, Object>> sameValues = Fx.rows(loader,
                    "SELECT e.key AS atrno,"
                    + "       (SELECT a.attr_json -> e.key FROM ecif.ecif_cust_attr a WHERE a.cust_id = ?)::text AS slim,"
                    + "       (e.value -> 'value')::text AS envelope"
                    + "  FROM model_cmp.cust_attr_envelope v,"
                    + "       LATERAL jsonb_each(v.attr_json) AS e"
                    + " WHERE v.cust_id = ? ORDER BY 1", custId, custId);
            journal.put("shape_values", sameValues);
            boolean identical = sameValues.stream()
                    .allMatch(r -> String.valueOf(r.get("slim")).equals(String.valueOf(r.get("envelope"))));
            checks.expect(identical, "both shapes hold the same value for every attribute");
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
