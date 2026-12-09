package poc.scenario.functional;

import poc.datagen.Canonical;
import poc.datagen.DatasetSpec;
import poc.datagen.Definitions;
import poc.datagen.Generator;
import poc.datagen.Keyed;
import poc.datagen.Manifest;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Looking a customer up by one of their attributes has to return exactly the customers who have
 * that value, at every selectivity.
 *
 * <p>The expected answer is produced by replaying the generator rather than by asking the database
 * a second question, so the two sides can disagree. Selectivities are chosen from what the loaded
 * data actually contains, and the smallest one the data can express is recorded, because a cohort
 * smaller than one customer cannot be tested at this scale.
 */
public final class ReverseLookup implements Scenario {

    private record Cohort(String atrno, String value, int expected, double selectivity) {
    }

    private final Checks checks = new Checks();
    private final List<Map<String, Object>> probes = new ArrayList<>();
    private final Map<String, Object> manifestSummary = new LinkedHashMap<>();

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        Manifest manifest = Fx.loadedDataset(ctx);
        DatasetSpec spec = Fx.specOf(manifest);
        int scale = spec.scaleCustomers();
        manifestSummary.put("dataset_id", manifest.datasetId());
        manifestSummary.put("scale_customers", scale);
        manifestSummary.put("smallest_expressible_selectivity_pct", 100.0 / scale);
        manifestSummary.put("selectivities_below_that", "NOT_RUN: a cohort smaller than one customer"
                + " cannot exist at this scale and needs a larger data set on a dedicated machine");

        Map<String, TreeSet<String>> members = membership(spec);
        manifestSummary.put("candidate_predicates", members.size());

        List<Cohort> cohorts = chooseCohorts(members, scale);
        manifestSummary.put("cohorts", cohorts);
        ctx.evidenceJson("predicate-manifest.json", manifestSummary);

        try (Connection app = Fx.as(ctx, "ecif_app"); Connection ro = Fx.as(ctx, "ecif_ro")) {
            for (Cohort cohort : cohorts) {
                TreeSet<String> expected = members.get(cohort.atrno() + '\u0001' + cohort.value());
                List<String> actual = Api.findAll(app, cohort.atrno(), cohort.value());
                TreeSet<String> actualSet = new TreeSet<>(Canonical.byteOrder());
                actualSet.addAll(actual);

                Map<String, Object> probe = new LinkedHashMap<>();
                probe.put("atrno", cohort.atrno());
                probe.put("value", cohort.value());
                probe.put("selectivity_pct", cohort.selectivity());
                probe.put("expected_rows", expected.size());
                probe.put("actual_rows", actual.size());
                probe.put("expected_hash", setHash(expected));
                probe.put("actual_hash", setHash(actualSet));
                probe.put("plan", Fx.explain(ro,
                        "SELECT cust_id FROM ecif.ecif_cust_attr WHERE attr_json @> ?::jsonb",
                        "{\"" + cohort.atrno() + "\":" + cohort.value() + "}"));
                probes.add(probe);

                checks.expect(expected.size() == actual.size() && expected.equals(actualSet),
                        "the lookup for " + cohort.atrno() + "=" + cohort.value()
                        + " at " + String.format("%.3f", cohort.selectivity()) + "% returns exactly the "
                        + expected.size() + " customers that hold it");
            }

            // A number and the characters that spell it are different values.
            Definitions.Definition number = Definitions.byCode(Definitions.ANNUAL_INCOME);
            String numericValue = firstValueOf(spec, number.atrno());
            if (numericValue != null) {
                List<String> asNumber = Api.findAll(app, number.atrno(), numericValue);
                List<String> asText = Api.findAll(app, number.atrno(), "\"" + numericValue + "\"");
                manifestSummary.put("number_probe_value", numericValue);
                manifestSummary.put("rows_matching_the_number", asNumber.size());
                manifestSummary.put("rows_matching_the_same_characters", asText.size());
                checks.expect(!asNumber.isEmpty() && asText.isEmpty(),
                        "a number and the characters that spell it are not the same value");
            }

            // Two conditions at once, joined both ways.
            if (cohorts.size() >= 2) {
                Cohort a = cohorts.getFirst();
                Cohort b = cohorts.get(cohorts.size() - 1);
                String docA = "{\"" + a.atrno() + "\":" + a.value() + "}";
                String docB = "{\"" + b.atrno() + "\":" + b.value() + "}";
                List<String> both = Fx.column(ro,
                        "SELECT cust_id FROM ecif.ecif_cust_attr"
                        + " WHERE attr_json @> ?::jsonb AND attr_json @> ?::jsonb ORDER BY cust_id", docA, docB);
                List<String> either = Fx.column(ro,
                        "SELECT cust_id FROM ecif.ecif_cust_attr"
                        + " WHERE attr_json @> ?::jsonb OR attr_json @> ?::jsonb ORDER BY cust_id", docA, docB);
                TreeSet<String> expectBoth = new TreeSet<>(Canonical.byteOrder());
                expectBoth.addAll(members.get(a.atrno() + '\u0001' + a.value()));
                expectBoth.retainAll(members.get(b.atrno() + '\u0001' + b.value()));
                TreeSet<String> expectEither = new TreeSet<>(Canonical.byteOrder());
                expectEither.addAll(members.get(a.atrno() + '\u0001' + a.value()));
                expectEither.addAll(members.get(b.atrno() + '\u0001' + b.value()));
                manifestSummary.put("both_conditions_expected", expectBoth.size());
                manifestSummary.put("both_conditions_actual", both.size());
                manifestSummary.put("either_condition_expected", expectEither.size());
                manifestSummary.put("either_condition_actual", either.size());
                checks.expect(both.size() == expectBoth.size() && expectBoth.containsAll(both),
                        "a query for two conditions at once returns exactly the customers that hold both");
                checks.expect(either.size() == expectEither.size() && expectEither.containsAll(either),
                        "a query for either condition returns exactly the customers that hold one of them");
                manifestSummary.put("plan_for_both", Fx.explain(ro,
                        "SELECT cust_id FROM ecif.ecif_cust_attr"
                        + " WHERE attr_json @> ?::jsonb AND attr_json @> ?::jsonb", docA, docB));
            }
        }

        ctx.evidenceJson("predicate-manifest.json", manifestSummary);
        ctx.evidenceJson("selectivity-probes.json", probes);
        ctx.metric("cohorts", probes.size());
        ctx.metric("scale_customers", scale);
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }

    /**
     * Replays the generator to find which customers hold which value, for the attributes whose
     * values come from a short list. Those are the ones whose selectivity can be aimed at.
     */
    private static Map<String, TreeSet<String>> membership(DatasetSpec spec) {
        Generator generator = new Generator(spec);
        Keyed keyed = new Keyed(spec.seed());
        Map<String, TreeSet<String>> out = new LinkedHashMap<>();
        for (long ordinal = 0; ordinal < spec.scaleCustomers(); ordinal++) {
            boolean company = DatasetSpec.isCompany(ordinal);
            char kind = company ? 'C' : 'P';
            String custId = company
                    ? "C:" + Generator.companyId(DatasetSpec.companySequence(ordinal))
                    : "P:" + Generator.personId(DatasetSpec.personSequence(ordinal));
            Map<String, Generator.Attribute> attributes =
                    generator.attributes(ordinal, kind, keyed.of("customer", ordinal));
            attributes.forEach((atrno, attribute) -> {
                Definitions.Definition d = attribute.definition();
                boolean shortList = d.hasOptions() || d.valueType() == Definitions.ValueType.BOOLEAN;
                if (shortList && !attribute.isNull()) {
                    out.computeIfAbsent(atrno + '\u0001' + attribute.canonicalText(),
                            k -> new TreeSet<>(Canonical.byteOrder())).add(custId);
                }
            });
        }
        return out;
    }

    /** One predicate per decade of selectivity, taken from what the data actually contains. */
    private static List<Cohort> chooseCohorts(Map<String, TreeSet<String>> members, int scale) {
        List<Cohort> all = new ArrayList<>();
        members.forEach((key, set) -> {
            int split = key.indexOf('\u0001');
            all.add(new Cohort(key.substring(0, split), key.substring(split + 1),
                    set.size(), 100.0 * set.size() / scale));
        });
        all.sort(Comparator.comparingInt(Cohort::expected));
        TreeMap<Double, Cohort> chosen = new TreeMap<>();
        for (double target : new double[]{0.1, 1, 5, 10, 25, 50}) {
            Cohort best = null;
            double bestDistance = Double.MAX_VALUE;
            for (Cohort c : all) {
                double distance = Math.abs(c.selectivity() - target);
                if (c.expected() > 0 && distance < bestDistance) {
                    bestDistance = distance;
                    best = c;
                }
            }
            if (best != null) {
                chosen.put(best.selectivity(), best);
            }
        }
        // The rarest predicate the data can express is worth testing whatever its size.
        if (!all.isEmpty()) {
            chosen.put(all.getFirst().selectivity(), all.getFirst());
        }
        return new ArrayList<>(chosen.values());
    }

    private static String firstValueOf(DatasetSpec spec, String atrno) {
        Generator generator = new Generator(spec);
        Keyed keyed = new Keyed(spec.seed());
        for (long ordinal = 0; ordinal < spec.scaleCustomers(); ordinal++) {
            if (DatasetSpec.isCompany(ordinal)) {
                continue;
            }
            Map<String, Generator.Attribute> attributes =
                    generator.attributes(ordinal, 'P', keyed.of("customer", ordinal));
            Generator.Attribute a = attributes.get(atrno);
            if (a != null && !a.isNull()) {
                return a.canonicalText();
            }
        }
        return null;
    }

    private static String setHash(java.util.Collection<String> ids) {
        return Canonical.sha256Hex(String.join("\n", ids));
    }
}
