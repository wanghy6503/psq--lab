package poc.scenario.functional;

import poc.datagen.Definitions;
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

/**
 * Six ways of having nothing, and what each of them answers.
 *
 * <p>The table this builds is the point: a key that was never set, a key whose value is recorded as
 * unknown, a key holding an empty string, an empty document, and the two root shapes the model
 * refuses. The text form of a value answers nothing for both the unknown value and the absent key,
 * which is exactly why a reader must not use it to tell them apart; the key-existence test does
 * tell them apart, and so does the type test.
 */
public final class NullSemantics implements Scenario {

    private static final String ACTOR = "SCN-JBN11";
    private static final String RUN = "scenario-jbn-11";

    private final Checks checks = new Checks();
    private final List<Map<String, Object>> truthTable = new ArrayList<>();
    private final Map<String, Object> refusals = new LinkedHashMap<>();

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
            Fx.createPerson(c, 30);
            Fx.createPerson(c, 31);
        }
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        String cust = Fx.personCustId(30);
        String emptyDoc = Fx.personCustId(31);
        Instant now = Instant.now();
        Definitions.Definition nullable = Fx.definition('P', Definitions.ValueType.STRING, false, true);
        Definitions.Definition plain = Definitions.all().stream()
                .filter(d -> d.appliesTo('P') && d.valueType() == Definitions.ValueType.STRING
                        && !d.hasOptions() && !d.nullable() && !d.atrno().equals(nullable.atrno()))
                .findFirst().orElseThrow();
        Definitions.Definition array = Fx.definition('P', Definitions.ValueType.ARRAY, false, false);
        Definitions.Definition object = Fx.definition('P', Definitions.ValueType.OBJECT, false, false);
        String never = Definitions.all().stream()
                .filter(d -> d.appliesTo('P'))
                .toList().getLast().atrno();

        try (Connection app = Fx.as(ctx, "ecif_app"); Connection ro = Fx.as(ctx, "ecif_ro")) {
            Map<String, String> doc = new LinkedHashMap<>();
            doc.put(nullable.atrno(), "null");
            doc.put(plain.atrno(), "\"\"");
            doc.put(array.atrno(), "[]");
            doc.put(object.atrno(), "{}");
            Api.upsert(app, Fx.uuidV7(), "seed", cust, 0L, Fx.document(doc), ACTOR, now, RUN);
            Api.upsert(app, Fx.uuidV7(), "seed-empty", emptyDoc, 0L, "{}", ACTOR, now, RUN);

            for (Map.Entry<String, String> described : Map.of(
                    nullable.atrno(), "a value recorded as unknown",
                    plain.atrno(), "an empty string",
                    array.atrno(), "an empty list",
                    object.atrno(), "an empty object",
                    never, "a key that was never set").entrySet()) {
                truthTable.add(probe(ro, app, cust, described.getKey(), described.getValue()));
            }

            Map<String, Object> unknown = find(nullable.atrno());
            Map<String, Object> missing = find(never);
            Map<String, Object> empty = find(plain.atrno());

            checks.expect("true".equals(unknown.get("key_exists")) && "null".equals(unknown.get("type")),
                    "a value recorded as unknown has a key and is of the null type");
            checks.expect("false".equals(missing.get("key_exists")) && missing.get("type") == null,
                    "a key that was never set has no key and no type");
            checks.expect("true".equals(empty.get("key_exists")) && "string".equals(empty.get("type"))
                            && "".equals(empty.get("text_form")),
                    "an empty string has a key, is of the string type and reads back as nothing");
            checks.safety("true".equals(unknown.get("text_form_is_null"))
                            && "true".equals(missing.get("text_form_is_null")),
                    "the text form cannot tell an unknown value from an absent key, so it must not be"
                    + " used to decide which one a document holds");
            checks.expect(!String.valueOf(unknown.get("key_exists")).equals(String.valueOf(missing.get("key_exists"))),
                    "the key-existence test does tell an unknown value from an absent key");
            checks.expect("false".equals(empty.get("text_form_is_null")),
                    "an empty string is not an absent value");

            // The document for a customer with nothing at all.
            Map<String, Object> wholeDocument = Fx.rows(ro,
                    "SELECT attr_json::text AS document, jsonb_typeof(attr_json) AS type,"
                    + "       (attr_json = '{}'::jsonb)::text AS is_empty_object,"
                    + "       (attr_json IS NULL)::text AS is_absent"
                    + "  FROM ecif.ecif_cust_attr WHERE cust_id = ?", emptyDoc).getFirst();
            refusals.put("customer_with_no_attributes", wholeDocument);
            checks.expect("object".equals(wholeDocument.get("type"))
                            && "true".equals(wholeDocument.get("is_empty_object")),
                    "a customer with no attributes holds an empty object");

            // Root shapes the model does not allow, through both doors.
            refusals.put("root_is_a_list_through_the_interface", Fx.attempt(() ->
                    Api.upsert(app, Fx.uuidV7(), "h", cust, null, "[]", ACTOR, now, RUN)));
            refusals.put("root_is_a_number_through_the_interface", Fx.attempt(() ->
                    Api.upsert(app, Fx.uuidV7(), "h", cust, null, "42", ACTOR, now, RUN)));
            refusals.put("root_is_text_through_the_interface", Fx.attempt(() ->
                    Api.upsert(app, Fx.uuidV7(), "h", cust, null, "\"nope\"", ACTOR, now, RUN)));
            checks.expect(String.valueOf(refusals.get("root_is_a_list_through_the_interface")).startsWith("JB011")
                            && String.valueOf(refusals.get("root_is_a_number_through_the_interface")).startsWith("JB011")
                            && String.valueOf(refusals.get("root_is_text_through_the_interface")).startsWith("JB011"),
                    "the interface refuses any document whose root is not an object");
        }

        try (Connection loader = Fx.as(ctx, "ecif_loader")) {
            refusals.put("root_is_a_list_written_directly", Fx.attempt(() ->
                    Fx.update(loader, "UPDATE ecif.ecif_cust_attr SET attr_json = '[]'::jsonb WHERE cust_id = ?", cust)));
            refusals.put("document_is_absent_written_directly", Fx.attempt(() ->
                    Fx.update(loader, "UPDATE ecif.ecif_cust_attr SET attr_json = NULL WHERE cust_id = ?", cust)));
            checks.expect(String.valueOf(refusals.get("root_is_a_list_written_directly")).startsWith("23514"),
                    "the table constraint refuses a root that is not an object even when written directly");
            checks.expect(String.valueOf(refusals.get("document_is_absent_written_directly")).startsWith("23502"),
                    "the table refuses an absent document even when written directly");
        }

        refusals.put("source_difference",
                "the source system makes an empty string and an absent value the same thing; here they"
                + " are different, so an import has to say which of the two a blank source field means");
        ctx.evidenceJson("null-semantics.json", truthTable);
        ctx.evidenceJson("refused-roots.json", refusals);
        ctx.metric("states_described", truthTable.size());
    }

    private Map<String, Object> probe(Connection ro, Connection app, String cust,
                                      String atrno, String description) throws Exception {
        Map<String, Object> row = Fx.rows(ro,
                "SELECT jsonb_exists(attr_json, ?)::text AS key_exists,"
                + "     jsonb_typeof(attr_json -> ?) AS type,"
                + "     (attr_json -> ?)::text AS value_form,"
                + "     attr_json ->> ? AS text_form,"
                + "     (attr_json ->> ? IS NULL)::text AS text_form_is_null"
                + "  FROM ecif.ecif_cust_attr WHERE cust_id = ?",
                atrno, atrno, atrno, atrno, atrno, cust).getFirst();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("state", description);
        out.put("atrno", atrno);
        out.putAll(row);
        out.put("reported_by_the_interface", Api.getAttribute(app, cust, atrno).path("state").asText());
        return out;
    }

    private Map<String, Object> find(String atrno) {
        return truthTable.stream().filter(r -> atrno.equals(r.get("atrno"))).findFirst().orElseThrow();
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
