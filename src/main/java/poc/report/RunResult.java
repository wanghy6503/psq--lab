package poc.report;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import poc.infra.Json;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * One recorded scenario result, read back from the evidence a run left behind.
 *
 * <p>Results are only ever read, never recomputed: the report states what the runs found, so a
 * scenario with no recorded result stays uncovered instead of being assumed to be fine.
 */
public record RunResult(String scenario, String verdict, String reason, List<String> hardFailures,
                        String evidenceGrade, String inventory, Instant started, String runId,
                        String directory, String resultPath, JsonNode metrics, List<String> evidence) {

    public boolean passed() {
        return "PASS".equals(verdict);
    }

    public boolean hasHardFailures() {
        return !hardFailures.isEmpty();
    }

    /**
     * Loads every {@code result.json} below the given roots. A run exported into the project tree
     * and the same run still in the work volume are the same evidence, so the first root that
     * carries a run wins and the later copy is skipped.
     */
    public static List<RunResult> loadAll(List<Path> roots, Path projectRoot) {
        List<RunResult> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Path root : roots) {
            if (root == null || !Files.isDirectory(root)) {
                continue;
            }
            for (Path runDir : listDirs(root)) {
                String runId = runDir.getFileName().toString();
                for (Path scenarioDir : listDirs(runDir)) {
                    Path file = scenarioDir.resolve("result.json");
                    if (!Files.isRegularFile(file)) {
                        continue;
                    }
                    String key = runId + "/" + scenarioDir.getFileName();
                    if (!seen.add(key)) {
                        continue;
                    }
                    RunResult r = read(file, runId, scenarioDir.getFileName().toString(), projectRoot);
                    if (r != null) {
                        out.add(r);
                    }
                }
            }
        }
        out.sort(Comparator.comparing(RunResult::started).thenComparing(RunResult::runId).thenComparing(RunResult::directory));
        return out;
    }

    /** Results per scenario id, each list ordered oldest first. */
    public static Map<String, List<RunResult>> byScenario(List<RunResult> results) {
        Map<String, List<RunResult>> m = new LinkedHashMap<>();
        results.forEach(r -> m.computeIfAbsent(r.scenario(), k -> new ArrayList<>()).add(r));
        return m;
    }

    private static RunResult read(Path file, String runId, String directory, Path projectRoot) {
        JsonNode n;
        try {
            n = Json.parse(Files.readString(file));
        } catch (IOException | RuntimeException e) {
            return null;
        }
        String scenario = n.path("scenario").asText("");
        if (scenario.isEmpty()) {
            return null;
        }
        return new RunResult(scenario,
                n.path("verdict").asText("INCONCLUSIVE"),
                n.path("reason").asText(""),
                texts(n.path("hard_failures")),
                n.path("evidence_grade").asText(""),
                n.path("inventory").asText(""),
                instant(n.path("started").asText("")),
                runId,
                directory,
                relative(file, projectRoot),
                n.has("metrics") ? n.path("metrics") : MissingNode.getInstance(),
                texts(n.path("evidence")));
    }

    private static List<Path> listDirs(Path dir) {
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(Files::isDirectory).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException("cannot list " + dir, e);
        }
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(v -> out.add(v.asText()));
        return List.copyOf(out);
    }

    private static Instant instant(String value) {
        try {
            return Instant.parse(value);
        } catch (RuntimeException e) {
            return Instant.EPOCH;
        }
    }

    private static String relative(Path file, Path projectRoot) {
        Path abs = file.toAbsolutePath().normalize();
        if (projectRoot != null && abs.startsWith(projectRoot)) {
            return projectRoot.relativize(abs).toString().replace('\\', '/');
        }
        return abs.toString().replace('\\', '/');
    }
}
