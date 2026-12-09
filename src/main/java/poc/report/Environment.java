package poc.report;

import com.fasterxml.jackson.databind.JsonNode;
import poc.infra.Json;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Evidence about the environment the runs happened in, and about the supply chain.
 *
 * <p>The capability probes matter to the report because a scenario blocked by a missing kernel
 * capability is a different fact from one that failed: the stack was never given the chance to be
 * wrong. Both are reported, never merged.
 */
public final class Environment {

    private static final Set<String> HEALTHY = Set.of("PASS", "SUPPORTED", "OK");

    public record Capability(String name, String status, String detail) {

        public boolean healthy() {
            return HEALTHY.contains(status);
        }
    }

    public record DoctorEvidence(String path, String timestamp, String inventory,
                                 Map<String, String> facts, List<Capability> checks) {

        public List<Capability> limitations() {
            return checks.stream().filter(c -> !c.healthy()).toList();
        }
    }

    public record LicenceEvidence(String path, List<String> blocking, int components, int componentsConfirmed,
                                  int javaDependencies, int javaBlocked, Map<String, Integer> vulnerabilities) {
    }

    private Environment() {
    }

    /** The newest doctor record, by file name, which carries the probe timestamp. */
    public static Optional<DoctorEvidence> doctor(Path dir, Path projectRoot) {
        return newest(dir, "doctor-", ".json").map(f -> {
            JsonNode n = read(f);
            Map<String, String> facts = new LinkedHashMap<>();
            for (String key : List.of("engine_cpus", "engine_memory_mb", "engine_mem_available_mb", "engine_os", "kernel")) {
                if (n.hasNonNull(key)) {
                    facts.put(key, n.path(key).asText());
                }
            }
            List<Capability> checks = new ArrayList<>();
            n.path("checks").forEach(c -> checks.add(new Capability(
                    c.path("name").asText(), c.path("status").asText(), c.path("detail").asText())));
            return new DoctorEvidence(relative(f, projectRoot), n.path("timestamp").asText(""),
                    n.path("inventory").asText(""), Map.copyOf(facts), List.copyOf(checks));
        });
    }

    /** The newest licence gate report, from the timestamped directory the gate writes into. */
    public static Optional<LicenceEvidence> licences(Path dir, Path projectRoot) {
        if (dir == null || !Files.isDirectory(dir)) {
            return Optional.empty();
        }
        Optional<Path> latest;
        try (Stream<Path> s = Files.list(dir)) {
            latest = s.filter(Files::isDirectory)
                    .map(p -> p.resolve("license-report.json"))
                    .filter(Files::isRegularFile)
                    .max(Comparator.comparing(p -> p.getParent().getFileName().toString()));
        } catch (IOException e) {
            return Optional.empty();
        }
        return latest.map(f -> {
            JsonNode n = read(f);
            List<String> blocking = new ArrayList<>();
            n.path("blocking").forEach(b -> blocking.add(b.asText()));
            JsonNode components = n.path("components");
            int confirmed = 0;
            for (JsonNode c : components) {
                if (c.path("confirmed").asBoolean(false)) {
                    confirmed++;
                }
            }
            JsonNode java = n.path("java");
            int javaBlocked = 0;
            for (JsonNode c : java.path("components")) {
                if (!"A".equals(c.path("class").asText())) {
                    javaBlocked++;
                }
            }
            Map<String, Integer> vulns = new LinkedHashMap<>();
            n.path("images").properties().forEach(e -> {
                JsonNode v = e.getValue().path("vulnerabilities");
                vulns.put(e.getKey() + " 可修補", v.path("high_critical_with_fix").asInt(0));
                vulns.put(e.getKey() + " 無修補", v.path("high_critical_without_fix").asInt(0));
            });
            return new LicenceEvidence(relative(f, projectRoot), List.copyOf(blocking),
                    components.size(), confirmed, java.path("count").asInt(0), javaBlocked, Map.copyOf(vulns));
        });
    }

    private static Optional<Path> newest(Path dir, String prefix, String suffix) {
        if (dir == null || !Files.isDirectory(dir)) {
            return Optional.empty();
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().startsWith(prefix) && p.getFileName().toString().endsWith(suffix))
                    .max(Comparator.comparing(p -> p.getFileName().toString()));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static JsonNode read(Path file) {
        try {
            return Json.parse(Files.readString(file));
        } catch (IOException | RuntimeException e) {
            return Json.parse("{}");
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
