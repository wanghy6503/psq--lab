package poc.report;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The traceability catalog: what has to be verified, and which scenario answers for it.
 *
 * <p>This is the only source of the scenario list. A scenario that is implemented but absent here
 * is reported as an extra result rather than being counted as coverage, and one listed here with no
 * implementation is reported as a hole, so the two can never quietly drift apart.
 */
public record Catalog(List<Requirement> requirements, List<ScenarioSpec> scenarios) {

    /** A capability that the proof of concept has to answer for, and how the community stack answers it. */
    public record Requirement(String id, String name, String communityApproach, String environment,
                              String gapOrLimit, List<String> scenarioIds) {
    }

    /**
     * One catalogued verification. {@code minEnvironment} is the smallest environment the scenario
     * can run in at all; {@code maxEvidenceGrade} is the grade its result can ultimately reach, so a
     * scenario marked HOST cannot be settled by a laboratory run however often it passes there.
     */
    public record ScenarioSpec(String id, String title, String requirementId, String category,
                               String priority, int phase, String minEnvironment,
                               String maxEvidenceGrade, String source) {

        public boolean needsHostEvidence() {
            return "HOST".equals(maxEvidenceGrade);
        }
    }

    public static Catalog load(Path requirementsCsv, Path scenariosCsv) {
        List<Requirement> reqs = new ArrayList<>();
        for (Map<String, String> r : Csv.read(requirementsCsv)) {
            reqs.add(new Requirement(r.get("id"), r.get("name"), r.get("community_approach"),
                    r.get("environment"), r.get("gap_or_limit"), splitIds(r.get("scenario_ids"))));
        }
        List<ScenarioSpec> scns = new ArrayList<>();
        for (Map<String, String> s : Csv.read(scenariosCsv)) {
            scns.add(new ScenarioSpec(s.get("id"), s.get("title"), s.get("requirement_id"), s.get("category"),
                    s.get("priority"), parsePhase(s.get("phase")), s.get("min_environment"),
                    s.get("max_evidence_grade"), s.get("source")));
        }
        return new Catalog(List.copyOf(reqs), List.copyOf(scns));
    }

    public Map<String, ScenarioSpec> byId() {
        Map<String, ScenarioSpec> m = new LinkedHashMap<>();
        scenarios.forEach(s -> m.put(s.id(), s));
        return m;
    }

    /** Scenarios of one requirement, taken from the scenario rows so the two files cannot disagree. */
    public List<ScenarioSpec> scenariosOf(String requirementId) {
        return scenarios.stream().filter(s -> requirementId.equals(s.requirementId())).toList();
    }

    private static List<String> splitIds(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split(";")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    private static int parsePhase(String value) {
        try {
            return Integer.parseInt(value.strip());
        } catch (NumberFormatException | NullPointerException e) {
            return -1;
        }
    }
}
