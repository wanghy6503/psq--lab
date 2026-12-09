package poc.report;

import poc.infra.Json;
import poc.report.Catalog.Requirement;
import poc.report.Catalog.ScenarioSpec;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Catalog entries and recorded results built by hand, so the roll-up rules can be tested alone. */
final class Fixtures {

    private Fixtures() {
    }

    static ScenarioSpec spec(String id, String requirementId, String maxEvidenceGrade) {
        return new ScenarioSpec(id, "場景 " + id, requirementId, "類別", "P0", 1, "L", maxEvidenceGrade, "new");
    }

    static ScenarioSpec spec(String id, String requirementId, String maxEvidenceGrade, String minEnvironment) {
        return new ScenarioSpec(id, "場景 " + id, requirementId, "類別", "P0", 1, minEnvironment, maxEvidenceGrade, "new");
    }

    /** One requirement per distinct requirement id, owning the scenarios that point at it. */
    static Catalog catalog(List<ScenarioSpec> specs) {
        Map<String, List<String>> byRequirement = new LinkedHashMap<>();
        specs.forEach(s -> byRequirement.computeIfAbsent(s.requirementId(), k -> new ArrayList<>()).add(s.id()));
        List<Requirement> requirements = byRequirement.entrySet().stream()
                .map(e -> new Requirement(e.getKey(), "需求 " + e.getKey(), "社群版作法", "L", "已知限制", e.getValue()))
                .toList();
        return new Catalog(requirements, specs);
    }

    static void result(Path root, String runId, String directory, String scenario, String verdict,
                       String evidenceGrade, String started, List<String> hardFailures) throws IOException {
        Path dir = root.resolve(runId).resolve(directory);
        Files.createDirectories(dir);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("scenario", scenario);
        m.put("verdict", verdict);
        m.put("reason", verdict + " 的記錄原因 " + scenario);
        m.put("hard_failures", hardFailures);
        m.put("evidence_grade", evidenceGrade);
        m.put("inventory", "local-min");
        m.put("started", started);
        m.put("finished", started);
        m.put("metrics", Map.of("sample", 1));
        m.put("evidence", List.of("timeline.log"));
        Json.writeFile(dir.resolve("result.json"), m);
    }

    static void result(Path root, String runId, String directory, String scenario, String verdict,
                       String evidenceGrade, String started) throws IOException {
        result(root, runId, directory, scenario, verdict, evidenceGrade, started, List.of());
    }

    static List<RunResult> load(Path root) {
        return RunResult.loadAll(List.of(root), root);
    }
}
