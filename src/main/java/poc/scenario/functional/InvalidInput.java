package poc.scenario.functional;

import poc.datagen.Definitions;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.math.BigDecimal;
import java.sql.Connection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Input the model cannot accept has to be refused before anything is written, and the refusal has
 * to say which rule it broke.
 *
 * <p>The strongest evidence here is the pair of hashes around the whole set of attempts: the
 * semantic hash of the attribute table is taken before the first bad document and after the last
 * one, and they have to be the same number. A rule that refused the document but left part of it
 * behind would change that hash.
 *
 * <p>Two doors are tested. One is the client library, which refuses a string that is not valid text
 * before it ever reaches the server. The other is the document check inside the interface, which
 * refuses a document whose keys repeat before the text is converted, because converting it first
 * would silently keep one of the duplicates and lose the clash.
 */
public final class InvalidInput implements Scenario {

    private static final String ACTOR = "SCN-JBN15";
    private static final String RUN = "scenario-jbn-15";

    private final Checks checks = new Checks();
    private final List<Map<String, Object>> attempts = new ArrayList<>();
    private final Map<String, Object> integrity = new LinkedHashMap<>();

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
            Fx.createPerson(c, 40);
            Fx.createCompany(c, 40);
        }
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        String person = Fx.personCustId(40);
        String company = Fx.companyCustId(40);
        Instant now = Instant.now();
        Definitions.Definition option = Fx.definition('P', Definitions.ValueType.STRING, true, false);
        Definitions.Definition number = Definitions.byCode(Definitions.ANNUAL_INCOME);
        Definitions.Definition companyOnly = Definitions.byCode(Definitions.COMPANY_STATE);

        try (Connection app = Fx.as(ctx, "ecif_app"); Connection ro = Fx.as(ctx, "ecif_ro")) {
            // A legal document first, so the table holds something a bad write could damage.
            String legal = "{\"" + number.atrno() + "\":1234.56}";
            Api.upsert(app, Fx.uuidV7(), "seed", person, 0L, legal, ACTOR, now, RUN);
            BigDecimal readBack = (BigDecimal) Fx.scalar(ro,
                    "SELECT (attr_json ->> ?)::numeric FROM ecif.ecif_cust_attr WHERE cust_id = ?",
                    number.atrno(), person);
            integrity.put("exact_decimal_written", "1234.56");
            integrity.put("exact_decimal_read_back", String.valueOf(readBack));
            checks.expect(readBack != null && readBack.compareTo(new BigDecimal("1234.56")) == 0,
                    "a decimal the definition allows is stored with every digit it was given");

            String hashBefore = Fx.scalarText(ro, "SELECT poc.table_root_hash('ecif.ecif_cust_attr'::regclass)");
            integrity.put("table_hash_before", hashBefore);

            String code = option.atrno();
            record(app, person, "the same key twice in one document",
                    "{\"" + code + "\":\"" + option.options().getFirst() + "\",\""
                            + code + "\":\"" + option.options().getLast() + "\"}", "JB011", now);
            // A zero byte cannot be stored in text at all, and the document check refuses the
            // escape that spells it before any conversion is attempted.
            record(app, person, "a zero byte written as an escape",
                    "{\"" + code + "\":\"a\\u0000b\"}", "JB011", now);
            record(app, person, "a number with more digits than the value may hold",
                    "{\"" + number.atrno() + "\":" + "9".repeat(400) + ".99}", "JB009", now);
            record(app, person, "a value that is not a number at all",
                    "{\"" + number.atrno() + "\":NaN}", "JB011", now);
            record(app, person, "a number written as positive infinity",
                    "{\"" + number.atrno() + "\":Infinity}", "JB011", now);
            record(app, person, "an attribute the dictionary does not define",
                    "{\"9999\":\"x\"}", "JB006", now);
            record(app, person, "an attribute this kind of customer cannot carry",
                    "{\"" + companyOnly.atrno() + "\":\"1\"}", "JB012", now);
            record(app, company, "an attribute the other kind of customer carries",
                    "{\"" + number.atrno() + "\":1.00}", "JB012", now);
            record(app, person, "a document that is not an object",
                    "[1,2,3]", "JB011", now);
            record(app, person, "text that is not a document at all",
                    "{oops", "JB011", now);

            // The client library refuses text that cannot be encoded, before the server sees it.
            Map<String, Object> clientSide = new LinkedHashMap<>();
            clientSide.put("case", "text containing a character that cannot stand alone");
            clientSide.put("refused_by", "the client library, before the request was sent");
            clientSide.put("outcome", Fx.attempt(() -> Api.upsert(app, Fx.uuidV7(), "h", person, null,
                    "{\"" + code + "\":\"a\uD800b\"}", ACTOR, now, RUN)));
            attempts.add(clientSide);
            clientSide.put("case2", "text containing a zero byte");
            clientSide.put("outcome2", Fx.attempt(() -> Api.upsert(app, Fx.uuidV7(), "h", person, null,
                    "{\"" + code + "\":\"a\u0000b\"}", ACTOR, now, RUN)));
            checks.expect(!"OK".equals(clientSide.get("outcome")) && !"OK".equals(clientSide.get("outcome2")),
                    "text that is not valid is refused before it reaches the server");

            String hashAfter = Fx.scalarText(ro, "SELECT poc.table_root_hash('ecif.ecif_cust_attr'::regclass)");
            integrity.put("table_hash_after", hashAfter);
            checks.safety(hashBefore.equals(hashAfter),
                    "no refused document changed anything: the table hashes the same before and after");

            long receipts = Fx.scalarLong(ro,
                    "SELECT count(*) FROM poc.operation_receipt WHERE cust_id IN (?, ?)", person, company);
            long audits = Fx.scalarLong(ro,
                    "SELECT count(*) FROM poc.customer_attr_audit WHERE cust_id IN (?, ?)", person, company);
            integrity.put("receipts", receipts);
            integrity.put("audit_entries", audits);
            checks.safety(receipts == 1 && audits == 1,
                    "only the one legal change left a receipt and a trail entry");
        }

        ctx.evidenceJson("validation-errors.json", attempts);
        ctx.evidenceJson("integrity.json", integrity);
        ctx.metric("refused_documents", attempts.size());
    }

    private void record(Connection app, String cust, String description, String document,
                        String expected, Instant now) {
        String outcome = Fx.attempt(() -> Api.upsert(app, Fx.uuidV7(), "h", cust, null,
                document, ACTOR, now, RUN));
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("case", description);
        row.put("document", Fx.abbreviate(document));
        row.put("expected_state", expected);
        row.put("outcome", outcome);
        attempts.add(row);
        checks.expect(outcome.startsWith(expected),
                description + " is refused with " + expected + ": " + outcome);
        if ("JB011".equals(expected) && description.contains("same key twice")) {
            checks.safety(outcome.startsWith("JB011"),
                    "a document whose keys repeat is refused rather than resolved by keeping one of them");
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
