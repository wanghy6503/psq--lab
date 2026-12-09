package poc.infra;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Licence and vulnerability gate.
 * <ol>
 *   <li>Selected components: the licence file is read from the shipped artifact (or the tagged
 *       source when the image carries none) and must contain the expected phrases.</li>
 *   <li>Java dependencies, direct and transitive, from the CycloneDX SBOM of the runtime classpath:
 *       every licence must map to class A; an unknown licence blocks.</li>
 *   <li>Image SBOMs (Syft): operating-system packages are inventoried by licence, never blocking.</li>
 *   <li>Vulnerabilities (Trivy): HIGH/CRITICAL findings that have a fixed version must be waived.</li>
 * </ol>
 */
public final class LicenseGate {

    private final Home home;
    private final VersionsLock lock;
    private final Docker docker;
    private final Consumer<String> log;
    private final JsonNode policy;
    private final List<String> blocking = new ArrayList<>();

    public LicenseGate(Home home, VersionsLock lock, Docker docker, Consumer<String> log) {
        this.home = home;
        this.lock = lock;
        this.docker = docker;
        this.log = log;
        this.policy = Json.readYaml(home.project("licenses/policy.yaml"));
    }

    public List<String> blocking() {
        return blocking;
    }

    public String image(String key, String track) {
        return switch (key) {
            case "pg-node" -> Images.pgNode(track);
            case "repo" -> Images.REPO;
            case "pgbouncer" -> Images.PGBOUNCER;
            case "tools" -> Images.TOOLS;
            case "harness" -> Images.HARNESS;
            default -> lock.text("third_party_images." + key);
        };
    }

    // ---------------------------------------------------------------- components

    public List<Map<String, Object>> components(String track) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (JsonNode c : policy.path("components")) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("component", c.path("name").asText());
            r.put("spdx", c.path("spdx").asText());
            String text;
            if (c.has("path")) {
                String img = image(c.path("image").asText(), track);
                r.put("source", img + ":" + c.path("path").asText());
                text = readFromImage(img, c.path("path").asText());
            } else {
                r.put("source", c.path("url").asText());
                Http.Response resp = new Http(null).get(c.path("url").asText());
                text = resp.ok() ? resp.body() : "";
            }
            List<String> missing = new ArrayList<>();
            c.path("expect").forEach(e -> {
                if (!text.contains(e.asText())) {
                    missing.add(e.asText());
                }
            });
            r.put("sha256", sha256(text));
            r.put("confirmed", !text.isEmpty() && missing.isEmpty());
            if (!missing.isEmpty() || text.isEmpty()) {
                r.put("missing_phrases", missing);
                blocking.add("licence of " + c.path("name").asText() + " not confirmed from " + r.get("source"));
            }
            out.add(r);
        }
        return out;
    }

    private String readFromImage(String image, String path) {
        Proc.Result create = docker.run("create", image);
        if (!create.ok()) {
            return "";
        }
        String id = create.outTrim();
        try {
            // `docker cp` to stdout emits a tar stream; the licence text is stored verbatim inside it.
            Proc.Result cp = docker.run("cp", "-L", id + ":" + path, "-");
            return cp.ok() ? cp.out() : "";
        } finally {
            docker.run("rm", "-f", id);
        }
    }

    // ---------------------------------------------------------------- java

    public Map<String, Object> java(Path bom) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (!Files.exists(bom)) {
            blocking.add("Java SBOM missing at " + bom + " (run the cyclonedxDirectBom task)");
            return out;
        }
        JsonNode root;
        try {
            root = Json.parse(Files.readString(bom));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        Map<String, String> aliases = new TreeMap<>();
        policy.path("java_license_aliases").properties().forEach(e -> aliases.put(e.getKey(), e.getValue().asText()));
        List<String> allowed = new ArrayList<>();
        policy.path("classes").path("A").forEach(a -> allowed.add(a.asText()));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (JsonNode comp : root.path("components")) {
            String coord = comp.path("group").asText() + ":" + comp.path("name").asText() + ":" + comp.path("version").asText();
            List<String> spdx = new ArrayList<>();
            for (JsonNode l : comp.path("licenses")) {
                JsonNode lic = l.path("license");
                String raw = lic.hasNonNull("id") ? lic.path("id").asText()
                        : lic.hasNonNull("name") ? lic.path("name").asText() : l.path("expression").asText();
                spdx.add(aliases.getOrDefault(raw, raw));
            }
            // A dual-licensed component is acceptable when any one offered licence is class A.
            boolean ok = !spdx.isEmpty() && spdx.stream().anyMatch(allowed::contains);
            rows.add(Map.of("component", coord, "licenses", spdx, "class", ok ? "A" : "BLOCKED"));
            if (!ok) {
                blocking.add("Java dependency " + coord + " has licence " + spdx);
            }
        }
        out.put("components", rows);
        out.put("count", rows.size());
        return out;
    }

    // ---------------------------------------------------------------- image SBOM and CVEs

    public Map<String, Object> imageSbom(String image, Path outFile) {
        Proc.Result r = docker.run(Duration.ofMinutes(15), List.of("run", "--rm", "-v", "/var/run/docker.sock:/var/run/docker.sock",
                lock.text("third_party_images.syft"), image, "-o", "cyclonedx-json", "-q"));
        Map<String, Object> summary = new LinkedHashMap<>();
        if (!r.ok()) {
            summary.put("error", r.err().strip());
            return summary;
        }
        try {
            Files.writeString(outFile, r.out());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        Map<String, Integer> byLicense = new TreeMap<>();
        JsonNode bom = Json.parse(r.out());
        for (JsonNode comp : bom.path("components")) {
            List<String> ls = new ArrayList<>();
            comp.path("licenses").forEach(l -> ls.add(l.path("license").hasNonNull("id") ? l.path("license").path("id").asText()
                    : l.path("license").hasNonNull("name") ? l.path("license").path("name").asText() : l.path("expression").asText()));
            byLicense.merge(ls.isEmpty() ? "(none declared)" : String.join(" | ", ls), 1, Integer::sum);
        }
        summary.put("components", bom.path("components").size());
        summary.put("by_license", byLicense);
        return summary;
    }

    public Map<String, Object> vulnerabilities(String image, Path outFile, List<String> waived) {
        docker.ensureVolume("pgpoc-trivy-cache");
        Proc.Result r = docker.run(Duration.ofMinutes(20), List.of("run", "--rm", "-v", "/var/run/docker.sock:/var/run/docker.sock",
                "-v", "pgpoc-trivy-cache:/root/.cache", lock.text("third_party_images.trivy"), "image", "--quiet", "--timeout", "20m",
                "--scanners", "vuln", "--severity", "HIGH,CRITICAL", "--format", "json", image));
        Map<String, Object> summary = new LinkedHashMap<>();
        if (!r.ok()) {
            summary.put("error", r.err().strip());
            blocking.add("vulnerability scan failed for " + image);
            return summary;
        }
        try {
            Files.writeString(outFile, r.out());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        int fixable = 0;
        int noFix = 0;
        List<String> open = new ArrayList<>();
        for (JsonNode res : Json.parse(r.out()).path("Results")) {
            for (JsonNode v : res.path("Vulnerabilities")) {
                String id = v.path("VulnerabilityID").asText();
                if (v.path("FixedVersion").asText().isBlank()) {
                    noFix++;
                } else {
                    fixable++;
                    if (!waived.contains(id)) {
                        open.add(id + " " + v.path("PkgName").asText() + " " + v.path("InstalledVersion").asText()
                                + " -> " + v.path("FixedVersion").asText());
                    }
                }
            }
        }
        summary.put("high_critical_with_fix", fixable);
        summary.put("high_critical_without_fix", noFix);
        summary.put("open_with_fix", open);
        if (!open.isEmpty()) {
            blocking.add(image + ": " + open.size() + " fixable HIGH/CRITICAL vulnerabilities without waiver");
        }
        return summary;
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public void log(String m) {
        log.accept(m);
    }
}
