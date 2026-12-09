package poc.scenario.functional;

import com.fasterxml.jackson.databind.JsonNode;
import poc.infra.Json;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The source keeps an option list as fifty pairs of numbered columns. The number of a pair is part
 * of what the option is, so the conversion has to leave it alone: a missing pair leaves a gap, and
 * the pairs after it keep their own numbers.
 *
 * <p>The sample row here is built to be ambiguous on purpose. It has a gap, a code with no label, a
 * label with no code, the same code in two places, a pair in the last slot, and a permission flag
 * with a value the target does not understand. None of those may be repaired by guessing: each one
 * has to end up in the rejection table, and the options that remain have to keep their numbers.
 */
public final class CamrOrdinal implements Scenario {

    private static final String ATRNO = "Z001";
    private static final String RUN_ID = "scenario-sch-06";

    private final Checks checks = new Checks();
    private final Map<String, Object> roundTrip = new LinkedHashMap<>();

    @Override
    public void prepare(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            Fx.removeFixtures(c);
        }
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        try (Connection c = Fx.as(ctx, "ecif_loader")) {
            StringBuilder columns = new StringBuilder("db_camr_atrno, db_camr_note, db_camr_pbrno");
            StringBuilder values = new StringBuilder("?, 'ordinal sample', 1");
            List<Object> args = new ArrayList<>();
            args.add(ATRNO);

            Map<Integer, String[]> slots = new LinkedHashMap<>();
            slots.put(1, new String[]{"1", "one"});            // a complete pair whose code repeats later
            slots.put(3, new String[]{"3", "three"});          // a complete pair after a gap
            slots.put(7, new String[]{"7", null});             // a code with no label
            slots.put(9, new String[]{null, "nine"});          // a label with no code
            slots.put(11, new String[]{"1", "one again"});     // the same code a second time
            slots.put(50, new String[]{"50", "fifty"});        // the last slot of the array
            slots.forEach((ordinal, pair) -> {
                if (pair[0] != null) {
                    columns.append(", db_camr_ctlno_").append(two(ordinal));
                    values.append(", ?");
                    args.add(pair[0]);
                }
                if (pair[1] != null) {
                    columns.append(", db_camr_ctlnm_").append(two(ordinal));
                    values.append(", ?");
                    args.add(pair[1]);
                }
            });
            for (int i = 1; i <= 20; i++) {
                Integer flag;
                if (i == 5) {
                    flag = 7;          // a value the target does not understand
                } else if (i == 6) {
                    flag = null;       // a slot the source left empty
                } else {
                    flag = i % 2;
                }
                if (flag != null) {
                    columns.append(", db_camr_empfg_").append(two(i));
                    values.append(", ?");
                    args.add(flag);
                }
            }
            Fx.update(c, "INSERT INTO compat.db_camr_dds (" + columns + ") VALUES (" + values + ")",
                    args.toArray());

            String document = Fx.scalarText(c, "SELECT poc.convert_camr_definition(?, ?)::text",
                    ATRNO, RUN_ID);
            JsonNode produced = Json.parse(document);
            roundTrip.put("source_slots", slots.entrySet().stream()
                    .collect(LinkedHashMap::new, (m, e) -> m.put(e.getKey(), List.of(
                            String.valueOf(e.getValue()[0]), String.valueOf(e.getValue()[1]))), Map::putAll));
            roundTrip.put("definition", produced);

            List<Integer> keptOrdinals = new ArrayList<>();
            List<String> keptCodes = new ArrayList<>();
            produced.path("options").forEach(o -> {
                keptOrdinals.add(o.path("ordinal").asInt());
                keptCodes.add(o.path("code").asText());
            });
            roundTrip.put("kept_ordinals", keptOrdinals);

            checks.expect(keptOrdinals.equals(List.of(3, 50)),
                    "only the pairs that can be read keep their place, and they keep their own numbers: "
                    + keptOrdinals);
            checks.expect(!keptCodes.contains("1"),
                    "a code used by two slots produces no option at all");
            checks.expect(keptOrdinals.contains(50),
                    "the pair in the last slot is not lost");
            checks.safety(keptOrdinals.stream().noneMatch(o -> o == 1 || o == 2),
                    "the gap before the second pair does not pull it forward");

            List<Integer> flagOrdinals = new ArrayList<>();
            Map<Integer, Integer> flags = new LinkedHashMap<>();
            produced.path("permissions").forEach(p -> {
                flagOrdinals.add(p.path("ordinal").asInt());
                flags.put(p.path("ordinal").asInt(), p.path("flag").asInt());
            });
            roundTrip.put("permission_flags", flags);
            checks.expect(!flagOrdinals.contains(5),
                    "a permission flag the target does not understand produces no entry");
            checks.expect(!flagOrdinals.contains(6),
                    "a permission slot the source left empty produces no entry");
            checks.expect(flagOrdinals.size() == 18,
                    "the remaining eighteen permission slots are kept: " + flagOrdinals.size());
            checks.expect(flags.getOrDefault(7, -1) == 1 && flags.getOrDefault(8, -1) == 0,
                    "a permission flag keeps the number of the slot it came from");

            List<Map<String, Object>> rejects = Fx.rows(c,
                    "SELECT source_column, reason_code, raw_sample FROM poc.import_reject"
                    + " WHERE run_id = ? ORDER BY source_column", RUN_ID);
            roundTrip.put("rejects", rejects);
            ctx.evidenceJson("rejects.json", rejects);

            List<String> reasons = rejects.stream().map(r -> r.get("reason_code") + ":" + r.get("source_column")).toList();
            checks.expect(reasons.contains("ORPHAN_CODE:db_camr_ctlno_07"),
                    "a code with no label is isolated");
            checks.expect(reasons.contains("ORPHAN_LABEL:db_camr_ctlnm_09"),
                    "a label with no code is isolated");
            checks.expect(reasons.contains("DUPLICATE_CODE:db_camr_ctlno_01")
                            && reasons.contains("DUPLICATE_CODE:db_camr_ctlno_11"),
                    "both slots that share a code are isolated, not merged into one");
            checks.expect(reasons.contains("UNKNOWN_PERMISSION:db_camr_empfg_05"),
                    "a permission flag outside the understood values is isolated");
            checks.expect(rejects.size() == 5, "exactly the five ambiguous slots are isolated: " + rejects.size());

            // The scalar columns of the source row have to survive the conversion as well.
            Map<String, Object> meta = Fx.rows(c,
                    "SELECT note, pbrno, value_type, version, active FROM ecif.ecif_camr_meta"
                    + " WHERE atrno = ?", ATRNO).getFirst();
            roundTrip.put("meta", meta);
            checks.expect("ordinal sample".equals(meta.get("note")),
                    "the scalar columns of the source row reach the definition");

            long history = Fx.scalarLong(c,
                    "SELECT count(*) FROM poc.attribute_definition_history WHERE atrno = ?", ATRNO);
            checks.expect(history == 1, "the conversion leaves a snapshot of the version it produced");
        }

        ctx.evidenceJson("camr-roundtrip.json", roundTrip);
        ctx.metric("rejected_slots", ((List<?>) roundTrip.get("rejects")).size());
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

    private static String two(int n) {
        return String.format("%02d", n);
    }
}
