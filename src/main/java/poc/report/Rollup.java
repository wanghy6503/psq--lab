package poc.report;

import poc.report.Catalog.Requirement;
import poc.report.Catalog.ScenarioSpec;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Rolls recorded results up to scenarios and then to requirements.
 *
 * <p>Two states exist here that no run can produce, because the absence of evidence has to be
 * visible rather than inferred: a scenario that is implemented but was never executed, and one the
 * catalog demands that nothing implements. Neither counts as coverage.
 */
public final class Rollup {

    public enum ScenarioStatus {
        PASS, FAIL, BLOCKED, INCONCLUSIVE, SKIPPED, NOT_RUN, NOT_IMPLEMENTED;

        public boolean isEvidenceOfSuccess() {
            return this == PASS;
        }
    }

    public enum RequirementState {
        FAIL("未通過"),
        INCOMPLETE("未完成"),
        PENDING_HOST("機制已驗證、待 HOST"),
        LAB_VERIFIED("LAB 已驗證");

        private final String label;

        RequirementState(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /**
     * What is known about one catalogued scenario.
     *
     * <p>{@code latest} is the newest recorded attempt and decides the status; the counts cover
     * every attempt ever recorded, so a scenario that only passes intermittently cannot hide behind
     * a lucky last run. {@code awaitingHost} marks a pass whose grade is below what the catalog
     * says the scenario's conclusion needs.
     */
    public record ScenarioRollup(ScenarioSpec spec, ScenarioStatus status, RunResult latest,
                                 int attempts, Map<String, Integer> verdictCounts,
                                 int latestRunAttempts, int latestRunPassed,
                                 boolean awaitingHost, List<String> hardFailures) {

        public String evidenceGrade() {
            return latest == null ? "" : latest.evidenceGrade();
        }

        public String reason() {
            return latest == null ? "" : latest.reason();
        }

        public String resultPath() {
            return latest == null ? "" : latest.resultPath();
        }

        public int count(ScenarioStatus s) {
            return verdictCounts.getOrDefault(s.name(), 0);
        }
    }

    /** A requirement's state, with every note that went into it kept, not only the deciding one. */
    public record RequirementRollup(Requirement requirement, RequirementState state,
                                    List<String> notes, List<ScenarioRollup> scenarios) {
    }

    public record Result(List<RequirementRollup> requirements, List<ScenarioRollup> scenarios,
                         List<RunResult> uncatalogued) {

        public Map<ScenarioStatus, Integer> statusCounts() {
            Map<ScenarioStatus, Integer> counts = new LinkedHashMap<>();
            for (ScenarioStatus s : ScenarioStatus.values()) {
                counts.put(s, 0);
            }
            scenarios.forEach(s -> counts.merge(s.status(), 1, Integer::sum));
            return counts;
        }

        public Map<RequirementState, Integer> stateCounts() {
            Map<RequirementState, Integer> counts = new LinkedHashMap<>();
            for (RequirementState s : RequirementState.values()) {
                counts.put(s, 0);
            }
            requirements.forEach(r -> counts.merge(r.state(), 1, Integer::sum));
            return counts;
        }

        public ScenarioRollup scenario(String id) {
            return scenarios.stream().filter(s -> s.spec().id().equals(id)).findFirst().orElse(null);
        }
    }

    private Rollup() {
    }

    public static Result of(Catalog catalog, List<RunResult> results, Set<String> implementedIds) {
        Map<String, List<RunResult>> byScenario = RunResult.byScenario(results);
        List<ScenarioRollup> scenarios = new ArrayList<>();
        for (ScenarioSpec spec : catalog.scenarios()) {
            scenarios.add(scenarioRollup(spec, byScenario.getOrDefault(spec.id(), List.of()), implementedIds));
        }
        List<RequirementRollup> requirements = new ArrayList<>();
        for (Requirement r : catalog.requirements()) {
            List<ScenarioRollup> own = scenarios.stream().filter(s -> r.id().equals(s.spec().requirementId())).toList();
            requirements.add(requirementRollup(r, own));
        }
        List<RunResult> uncatalogued = results.stream()
                .filter(x -> catalog.byId().get(x.scenario()) == null)
                .toList();
        return new Result(List.copyOf(requirements), List.copyOf(scenarios), uncatalogued);
    }

    private static ScenarioRollup scenarioRollup(ScenarioSpec spec, List<RunResult> own, Set<String> implementedIds) {
        if (own.isEmpty()) {
            ScenarioStatus s = implementedIds.contains(spec.id()) ? ScenarioStatus.NOT_RUN : ScenarioStatus.NOT_IMPLEMENTED;
            return new ScenarioRollup(spec, s, null, 0, Map.of(), 0, 0, false, List.of());
        }
        RunResult latest = own.getLast();
        Map<String, Integer> counts = new TreeMap<>();
        own.forEach(r -> counts.merge(r.verdict(), 1, Integer::sum));

        // Repetitions of one scenario live side by side in a single run directory, so the newest
        // run is the right denominator for "how many of this round's attempts held".
        List<RunResult> latestRun = own.stream().filter(r -> r.runId().equals(latest.runId())).toList();
        int latestRunPassed = (int) latestRun.stream().filter(RunResult::passed).count();

        ScenarioStatus status = status(latest.verdict());
        boolean awaitingHost = status == ScenarioStatus.PASS
                && spec.needsHostEvidence()
                && !"HOST".equals(latest.evidenceGrade());
        return new ScenarioRollup(spec, status, latest, own.size(), Map.copyOf(counts),
                latestRun.size(), latestRunPassed, awaitingHost, latest.hardFailures());
    }

    private static RequirementRollup requirementRollup(Requirement r, List<ScenarioRollup> own) {
        List<String> notes = new ArrayList<>();
        boolean failed = false;
        boolean incomplete = false;
        boolean pendingHost = false;
        if (own.isEmpty()) {
            return new RequirementRollup(r, RequirementState.INCOMPLETE,
                    List.of("此需求沒有對應的場景"), List.of());
        }
        for (ScenarioRollup s : own) {
            String id = s.spec().id();
            switch (s.status()) {
                case FAIL -> {
                    failed = true;
                    notes.add(id + " 判定 FAIL：" + brief(s.reason()));
                }
                case BLOCKED -> {
                    incomplete = true;
                    notes.add(id + " 判定 BLOCKED：" + brief(s.reason()));
                }
                case INCONCLUSIVE -> {
                    incomplete = true;
                    notes.add(id + " 判定 INCONCLUSIVE：" + brief(s.reason()));
                }
                case SKIPPED -> {
                    incomplete = true;
                    notes.add(id + " 已跳過：" + brief(s.reason()));
                }
                case NOT_RUN -> {
                    incomplete = true;
                    notes.add(id + " 已實作但尚未執行，無證據");
                }
                case NOT_IMPLEMENTED -> {
                    incomplete = true;
                    notes.add(id + " catalog 已列入但尚未實作，無證據");
                }
                case PASS -> {
                    if (s.awaitingHost()) {
                        pendingHost = true;
                        notes.add(id + " 以 " + s.evidenceGrade() + " 等級通過，但其結論需要 HOST 等級證據，須於獨立機器重測");
                    }
                }
            }
        }
        RequirementState state = failed ? RequirementState.FAIL
                : incomplete ? RequirementState.INCOMPLETE
                : pendingHost ? RequirementState.PENDING_HOST
                : RequirementState.LAB_VERIFIED;
        return new RequirementRollup(r, state, List.copyOf(notes), own);
    }

    private static ScenarioStatus status(String verdict) {
        try {
            return ScenarioStatus.valueOf(verdict);
        } catch (IllegalArgumentException e) {
            return ScenarioStatus.INCONCLUSIVE;
        }
    }

    private static String brief(String reason) {
        if (reason == null || reason.isBlank()) {
            return "（未記錄原因）";
        }
        String s = reason.strip().replace('\n', ' ');
        return s.length() <= 160 ? s : s.substring(0, 160) + "…";
    }
}
