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
 * The business role is meant to hold no privilege on any table: everything it may do is a function,
 * and the functions run as an owner that cannot log in.
 *
 * <p>Each table the model protects is written to directly as that role and has to refuse, then the
 * same change is made through the interface and has to succeed. Two ways of getting around the
 * interface are tried as well: putting a schema of one's own in front of the names the function
 * uses, and reaching the function through the privilege everyone has by default.
 *
 * <p>One finding is recorded rather than asserted: default privileges do not keep a newly created
 * function away from everyone. The deployed functions are closed because each migration closes them
 * explicitly, which is what this checks; a function added later without that line would be open.
 */
public final class RoleSeparation implements Scenario {

    private static final String ACTOR = "SCN-SEC02";
    private static final String RUN = "scenario-sec-02";

    private final Checks checks = new Checks();
    private final List<Map<String, Object>> refusals = new ArrayList<>();
    private final Map<String, Object> report = new LinkedHashMap<>();

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
            Fx.createPerson(c, 110);
        }
        try (Connection su = Fx.as(ctx, "postgres")) {
            Fx.exec(su, "DROP SCHEMA IF EXISTS scenario_attack CASCADE");
        }
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        String cust = Fx.personCustId(110);
        Definitions.Definition option = Fx.definition('P', Definitions.ValueType.STRING, true, false);
        String document = "{\"" + option.atrno() + "\":\"" + option.options().getFirst() + "\"}";

        try (Connection ro = Fx.as(ctx, "ecif_ro")) {
            List<Map<String, Object>> roles = Fx.rows(ro,
                    "SELECT rolname AS role, rolcanlogin AS can_log_in, rolsuper AS is_superuser,"
                    + "   rolbypassrls AS bypasses_row_security,"
                    + "   pg_has_role(rolname, 'pg_monitor', 'member') AS reads_statistics"
                    + "  FROM pg_roles WHERE rolname NOT LIKE 'pg\\_%' ORDER BY rolname");
            report.put("roles", roles);
            Map<String, Object> owner = roles.stream()
                    .filter(r -> "ecif_owner".equals(r.get("role"))).findFirst().orElseThrow();
            checks.safety(Boolean.FALSE.equals(owner.get("can_log_in"))
                            && Boolean.FALSE.equals(owner.get("is_superuser")),
                    "the role that owns the functions cannot log in and is not a superuser");
            long superusers = roles.stream()
                    .filter(r -> Boolean.TRUE.equals(r.get("is_superuser"))
                            && Boolean.TRUE.equals(r.get("can_log_in"))).count();
            report.put("login_roles_that_are_superusers", superusers);
            checks.expect(superusers <= 1,
                    "only the administration role is both able to log in and a superuser: " + superusers);

            long appGrants = Fx.scalarLong(ro,
                    "SELECT count(*) FROM information_schema.table_privileges"
                    + " WHERE grantee = 'ecif_app'");
            report.put("table_privileges_held_by_the_business_role", appGrants);
            checks.safety(appGrants == 0, "the business role holds no privilege on any table");

            List<Map<String, Object>> functions = Fx.rows(ro,
                    "SELECT n.nspname || '.' || p.proname AS function,"
                    + "   pg_get_userbyid(p.proowner) AS owner, p.prosecdef AS runs_as_owner,"
                    + "   array_to_string(p.proconfig, ', ') AS settings,"
                    + "   has_function_privilege('public', p.oid, 'EXECUTE') AS everyone_may_run,"
                    + "   has_function_privilege('ecif_app', p.oid, 'EXECUTE') AS business_role_may_run,"
                    + "   md5(pg_get_functiondef(p.oid)) AS definition_hash"
                    + "  FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace"
                    + " WHERE n.nspname IN ('ecif_api', 'poc') ORDER BY 1");
            report.put("functions", functions);
            boolean allClosed = functions.stream()
                    .noneMatch(f -> Boolean.TRUE.equals(f.get("everyone_may_run")));
            checks.safety(allClosed, "no function in the protected schemas may be run by everyone");
            boolean apiPinned = functions.stream()
                    .filter(f -> String.valueOf(f.get("function")).startsWith("ecif_api."))
                    .allMatch(f -> Boolean.TRUE.equals(f.get("runs_as_owner"))
                            || !Boolean.TRUE.equals(f.get("business_role_may_run")));
            checks.expect(apiPinned, "every function the business role may run is one that runs as the owner");
            boolean searchPathFixed = functions.stream()
                    .allMatch(f -> String.valueOf(f.get("settings")).contains("search_path="));
            checks.safety(searchPathFixed,
                    "every function pins the names it resolves rather than taking them from the caller");
        }

        // Direct writes as the business role, one per protected table.
        try (Connection app = Fx.as(ctx, "ecif_app")) {
            refuse(app, "change a customer's attributes directly",
                    "UPDATE ecif.ecif_cust_attr SET operator = 'x'");
            refuse(app, "write a trail entry directly",
                    "INSERT INTO poc.customer_attr_audit"
                    + " (at, origin, cust_id, old_version, new_version, before_exists, after_exists, patch)"
                    + " VALUES (now(), 'SEED', 'P:T9', 0, 1, false, true, '{}'::jsonb)");
            refuse(app, "write a receipt directly",
                    "INSERT INTO poc.operation_receipt"
                    + " (request_id, request_time, request_hash, operation, cust_id, outcome,"
                    + "  result_version, business_result)"
                    + " VALUES (uuidv7(), now(), 'h', 'UPSERT', 'P:T9', 'APPLIED', 1, '{}'::jsonb)");
            refuse(app, "change a definition directly",
                    "UPDATE ecif.ecif_camr_meta SET active = false");
            refuse(app, "read a customer's attributes directly",
                    "SELECT 1 FROM ecif.ecif_cust_attr");
            refuse(app, "read the receipts directly",
                    "SELECT 1 FROM poc.operation_receipt");
            refuse(app, "create an object in a schema the functions trust",
                    "CREATE TABLE ecif.taken_over (x int)");
            refuse(app, "reach the worker the interface uses",
                    "SELECT ecif_api.apply_change('UPSERT', uuidv7(), 'h', 'P:T9', NULL, '{}', NULL,"
                    + " 'a', now(), NULL)");
            refuse(app, "age out a month of history",
                    "SELECT poc.drop_expired_partitions('poc.operation_receipt'::regclass, 0, false)");

            // The same change through the door that is open.
            Api.Result allowed = Api.upsert(app, Fx.uuidV7(),
                    Fx.intentHash("UPSERT", cust, document, ACTOR), cust, 0L, document, ACTOR,
                    Instant.now(), RUN);
            report.put("change_through_the_interface", allowed.raw());
            checks.expect(allowed.applied(),
                    "the change the business role could not make directly succeeds through the interface");

            // Putting a schema of one's own in front of the names the function uses.
            report.put("name_hijack", hijack(ctx, app, cust, option));

            // Values that would be dangerous if they were ever treated as instructions.
            List<Map<String, Object>> injections = new ArrayList<>();
            for (String payload : List.of(
                    "'); DROP TABLE ecif.ecif_cust_attr; --",
                    "$$; DROP TABLE ecif.ecif_cust_attr; $$",
                    "1\"; DELETE FROM poc.operation_receipt WHERE \"\"=\"")) {
                String change = "{\"" + option.atrno() + "\":" + poc.datagen.Canonical.string(payload) + "}";
                String outcome = Fx.attempt(() -> Api.upsert(app, Fx.uuidV7(), "h", cust, null,
                        change, ACTOR, Instant.now(), RUN));
                injections.add(Map.of("payload", payload, "outcome", outcome));
            }
            report.put("values_that_look_like_instructions", injections);
        }

        try (Connection ro = Fx.as(ctx, "ecif_ro")) {
            long tablesStillThere = Fx.scalarLong(ro,
                    "SELECT count(*) FROM pg_class WHERE oid IN"
                    + " ('ecif.ecif_cust_attr'::regclass, 'poc.operation_receipt'::regclass)");
            report.put("protected_tables_still_present", tablesStillThere);
            checks.safety(tablesStillThere == 2,
                    "nothing a value contained was ever run as an instruction");

            // What a function gets when nobody closes it explicitly.
            report.put("default_privilege_finding", defaultPrivilegeFinding(ctx));
        }

        ctx.evidenceJson("refusals.json", refusals);
        ctx.evidenceJson("role-separation.json", report);
        ctx.metric("direct_writes_refused", refusals.size());
    }

    /** Creates a schema in front of the search path and checks the function ignores it. */
    private Map<String, Object> hijack(ScenarioContext ctx, Connection app, String cust,
                                       Definitions.Definition option) throws Exception {
        Map<String, Object> out = new LinkedHashMap<>();
        try (Connection su = Fx.as(ctx, "postgres")) {
            Fx.exec(su, "CREATE SCHEMA scenario_attack");
            Fx.exec(su, "CREATE TABLE scenario_attack.ecif_cust_attr (cust_id text, attr_json jsonb)");
            Fx.exec(su, "CREATE TABLE scenario_attack.customer_registry (cust_id text, attr_version bigint)");
            Fx.exec(su, "GRANT USAGE ON SCHEMA scenario_attack TO ecif_app");
            Fx.exec(su, "GRANT ALL ON ALL TABLES IN SCHEMA scenario_attack TO ecif_app");
        }
        out.put("decoy_schema", "scenario_attack");
        out.put("setting_the_path", Fx.attempt(() ->
                Fx.exec(app, "SET search_path = scenario_attack, pg_catalog, pg_temp")));
        out.put("temporary_objects", Fx.attempt(() ->
                Fx.exec(app, "CREATE TEMP TABLE ecif_cust_attr (x int)")));

        String change = "{\"" + option.atrno() + "\":\"" + option.options().getLast() + "\"}";
        String outcome = Fx.attempt(() -> Api.patch(app, Fx.uuidV7(),
                Fx.intentHash("PATCH", cust, change, ACTOR), cust, null, change, ACTOR,
                Instant.now(), RUN));
        out.put("change_made_with_the_path_in_place", outcome);

        // The decoy schema is readable only by the role that made it, so both counts are read
        // from there rather than giving the reporting role access to it.
        try (Connection su = Fx.as(ctx, "postgres")) {
            long decoyRows = Fx.scalarLong(su, "SELECT count(*) FROM scenario_attack.ecif_cust_attr");
            String realValue = Fx.scalarText(su,
                    "SELECT attr_json ->> ? FROM ecif.ecif_cust_attr WHERE cust_id = ?",
                    option.atrno(), cust);
            out.put("rows_in_the_decoy", decoyRows);
            out.put("value_in_the_real_table", realValue);
            checks.safety(decoyRows == 0,
                    "a schema placed in front of the names the function uses receives nothing");
            checks.expect(option.options().getLast().equals(realValue),
                    "the change went to the real table despite the path");
        }
        Fx.exec(app, "RESET search_path");
        return out;
    }

    /** Records what a function created with no explicit grant is open to. */
    private Map<String, Object> defaultPrivilegeFinding(ScenarioContext ctx) throws Exception {
        Map<String, Object> out = new LinkedHashMap<>();
        try (Connection su = Fx.as(ctx, "postgres")) {
            Fx.exec(su, "CREATE SCHEMA IF NOT EXISTS scenario_attack");
            Fx.exec(su, "GRANT CREATE ON SCHEMA scenario_attack TO ecif_owner");
            Fx.exec(su, "SET ROLE ecif_owner");
            Fx.exec(su, "CREATE FUNCTION scenario_attack.freshly_created() RETURNS int"
                    + " LANGUAGE sql AS 'SELECT 1'");
            Fx.exec(su, "RESET ROLE");
            boolean open = Boolean.TRUE.equals(Fx.scalar(su,
                    "SELECT has_function_privilege('public', 'scenario_attack.freshly_created()', 'EXECUTE')"));
            out.put("a_new_function_is_open_to_everyone", open);
            out.put("finding", open
                    ? "a function is executable by everyone the moment it exists, and default"
                      + " privileges do not change that, so every migration has to close each"
                      + " function it creates; the deployed ones are closed, which is what the"
                      + " check above confirms"
                    : "a new function here is not open to everyone");
        }
        return out;
    }

    private void refuse(Connection app, String description, String statement) {
        String outcome = Fx.attempt(() -> Fx.exec(app, statement));
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("attempt", description);
        row.put("statement", Fx.abbreviate(statement));
        row.put("outcome", outcome);
        refusals.add(row);
        checks.safety(outcome.startsWith("42501"),
                "the business role cannot " + description + ": " + outcome);
    }

    @Override
    public void cleanup(ScenarioContext ctx) throws Exception {
        try (Connection su = Fx.as(ctx, "postgres")) {
            Fx.exec(su, "DROP SCHEMA IF EXISTS scenario_attack CASCADE");
        }
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
