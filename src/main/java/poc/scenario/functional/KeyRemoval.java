package poc.scenario.functional;

import poc.datagen.Definitions;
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
 * Removing an attribute and recording that its value is unknown are different things, and the
 * difference has to survive in the stored document.
 *
 * <p>Removing a key that is not there is not an error here: it reports that nothing changed and
 * writes no trail entry, and reports the same thing however many times it is repeated. Every
 * removal that did change something is traceable in the trail.
 */
public final class KeyRemoval implements Scenario {

    private static final String ACTOR = "SCN-JBN09";
    private static final String RUN = "scenario-jbn-09";

    private final Checks checks = new Checks();
    private final Map<String, Object> story = new LinkedHashMap<>();

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
            Fx.createPerson(c, 20);
        }
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        String cust = Fx.personCustId(20);
        Instant now = Instant.now();
        Definitions.Definition nullable = Fx.definition('P', Definitions.ValueType.STRING, false, true);
        Definitions.Definition removable = Fx.definition('P', Definitions.ValueType.STRING, true, false);
        String absent = Definitions.all().stream()
                .filter(d -> d.appliesTo('P') && !d.atrno().equals(nullable.atrno())
                        && !d.atrno().equals(removable.atrno()))
                .toList().getLast().atrno();

        try (Connection app = Fx.as(ctx, "ecif_app"); Connection ro = Fx.as(ctx, "ecif_ro")) {
            Map<String, String> doc = new LinkedHashMap<>();
            doc.put(nullable.atrno(), "null");
            doc.put(removable.atrno(), "\"" + removable.options().getFirst() + "\"");
            String document = Fx.document(doc);
            Api.upsert(app, Fx.uuidV7(), "seed", cust, 0L, document, ACTOR, now, RUN);
            story.put("starting_document", document);

            Map<String, Object> before = states(ro, cust, nullable.atrno(), removable.atrno(), absent);
            story.put("before", before);
            checks.expect("true".equals(String.valueOf(before.get("nullable_present")))
                            && "null".equals(before.get("nullable_type")),
                    "a value recorded as unknown keeps its key and is of the null type");
            checks.expect("false".equals(String.valueOf(before.get("absent_present"))),
                    "an attribute that was never set has no key");

            long version = Fx.scalarLong(ro, "SELECT attr_version FROM poc.customer_registry WHERE cust_id = ?", cust);
            UUID removeId = Fx.uuidV7();
            Api.Result removed = Api.deleteKeys(app, removeId, "remove-one", cust, version,
                    new String[]{removable.atrno()}, ACTOR, now, RUN);
            story.put("remove", removed.raw());
            checks.expect(removed.applied() && removed.deletedKeys().equals(List.of(removable.atrno())),
                    "removing a key that is there reports it as removed");

            Map<String, Object> after = states(ro, cust, nullable.atrno(), removable.atrno(), absent);
            story.put("after", after);
            checks.safety("false".equals(String.valueOf(after.get("removed_present"))),
                    "a removed key is gone from the document, not left holding a null");
            checks.expect("true".equals(String.valueOf(after.get("nullable_present"))),
                    "removing one key leaves the key recorded as unknown alone");

            // The state the interface reports has to tell the two apart even though the text form
            // of both reads as nothing.
            Map<String, Object> reported = new LinkedHashMap<>();
            reported.put("unknown_value", Api.getAttribute(app, cust, nullable.atrno()).path("state").asText());
            reported.put("removed_key", Api.getAttribute(app, cust, removable.atrno()).path("state").asText());
            reported.put("never_set_key", Api.getAttribute(app, cust, absent).path("state").asText());
            story.put("reported_states", reported);
            checks.expect("NULL".equals(reported.get("unknown_value"))
                            && "MISSING".equals(reported.get("removed_key"))
                            && "MISSING".equals(reported.get("never_set_key")),
                    "the interface reports an unknown value and an absent key as different states");

            // Repeating a removal is not an error and leaves no new trail entry.
            long auditBefore = Fx.scalarLong(ro,
                    "SELECT count(*) FROM poc.customer_attr_audit WHERE cust_id = ?", cust);
            long nowVersion = Fx.scalarLong(ro,
                    "SELECT attr_version FROM poc.customer_registry WHERE cust_id = ?", cust);
            Api.Result again = Api.deleteKeys(app, Fx.uuidV7(), "remove-again", cust, nowVersion,
                    new String[]{removable.atrno()}, ACTOR, now, RUN);
            Api.Result third = Api.deleteKeys(app, Fx.uuidV7(), "remove-third", cust, nowVersion,
                    new String[]{removable.atrno()}, ACTOR, now, RUN);
            long auditAfter = Fx.scalarLong(ro,
                    "SELECT count(*) FROM poc.customer_attr_audit WHERE cust_id = ?", cust);
            long versionAfter = Fx.scalarLong(ro,
                    "SELECT attr_version FROM poc.customer_registry WHERE cust_id = ?", cust);
            story.put("repeat_removal", List.of(again.raw(), third.raw()));
            checks.expect("NO_CHANGE".equals(again.status()) && "NO_CHANGE".equals(third.status()),
                    "removing a key that is not there reports that nothing changed, every time");
            checks.expect(auditAfter == auditBefore && versionAfter == nowVersion,
                    "a removal that changed nothing writes no trail entry and does not move the version");

            // Every removal that did change something is traceable.
            List<Map<String, Object>> trail = Fx.rows(ro,
                    "SELECT new_version, patch ->> 'operation' AS operation,"
                    + "       patch -> 'deletedKeys' AS removed, request_id::text AS request"
                    + "  FROM poc.customer_attr_audit WHERE cust_id = ? ORDER BY new_version", cust);
            story.put("trail", trail);
            boolean traceable = trail.stream().anyMatch(r ->
                    "DELETE_KEYS".equals(r.get("operation"))
                    && String.valueOf(r.get("removed")).contains(removable.atrno())
                    && removeId.toString().equals(r.get("request")));
            checks.expect(traceable, "the removal is traceable to the request that asked for it");
        }

        ctx.evidenceJson("key-removal.json", story);
    }

    private static Map<String, Object> states(Connection ro, String cust, String nullable,
                                              String removable, String absent) throws java.sql.SQLException {
        // The key-existence operator shares its spelling with a parameter marker, so the function
        // form of the same test is used wherever the key comes from a parameter.
        return Fx.rows(ro,
                "SELECT jsonb_exists(attr_json, ?)::text AS nullable_present,"
                + "     jsonb_typeof(attr_json -> ?) AS nullable_type,"
                + "     jsonb_exists(attr_json, ?)::text AS removed_present,"
                + "     jsonb_exists(attr_json, ?)::text AS absent_present,"
                + "     attr_json::text AS document"
                + "  FROM ecif.ecif_cust_attr WHERE cust_id = ?",
                nullable, nullable, removable, absent, cust).getFirst();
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
