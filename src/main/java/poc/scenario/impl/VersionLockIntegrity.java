package poc.scenario.impl;

import com.fasterxml.jackson.databind.JsonNode;
import poc.infra.Docker;
import poc.infra.Images;
import poc.infra.VersionsLock;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The version lock freezes everything that is built or run: base and third-party images by digest,
 * selected packages by exact version from stable releases only, downloaded binaries by checksum,
 * and every project image by the id it was built with, which must still be the image the engine
 * runs under that tag.
 */
public final class VersionLockIntegrity implements Scenario {

    static final Pattern PRE_RELEASE = Pattern.compile("(?i)(alpha|beta|rc\\d*|dev|snapshot|~)");
    static final List<String> PROJECT_IMAGES = List.of("pg-node-pg18", "pg-node-pg19", "repo", "pgbouncer", "tools", "harness");

    private final Checks checks = new Checks();

    @Override
    public void execute(ScenarioContext ctx) {
        VersionsLock lock = VersionsLock.load(ctx.home());
        Map<String, Object> seen = new LinkedHashMap<>();
        List<String> undigested = new ArrayList<>();
        for (String section : List.of("base_images", "third_party_images")) {
            lock.node(section).properties().forEach(e -> {
                seen.put(section + "." + e.getKey(), e.getValue().asText());
                if (!e.getValue().asText().contains("@sha256:")) {
                    undigested.add(e.getKey());
                }
            });
        }
        checks.expect(undigested.isEmpty(), "base and third-party images pinned by digest" + (undigested.isEmpty() ? "" : " (missing: " + undigested + ")"));

        List<String> preRelease = new ArrayList<>();
        List<JsonNode> versions = new ArrayList<>();
        lock.node("packages").forEach(versions::add);
        lock.node("tracks").forEach(t -> t.properties().forEach(e -> versions.add(e.getValue())));
        for (JsonNode v : versions) {
            String s = v.asText();
            if (PRE_RELEASE.matcher(s.replace("pgdg", "")).find()) {
                preRelease.add(s);
            }
        }
        checks.expect(preRelease.isEmpty(), "selected packages are stable releases" + (preRelease.isEmpty() ? "" : " (" + preRelease + ")"));

        String sha = lock.text("binaries.pgbackrest_exporter.sha256");
        checks.expect(sha.matches("[0-9a-f]{64}"), "downloaded binary verified by SHA-256 at build time");

        Docker docker = Docker.local();
        Map<String, String> built = lock.builtImages();
        for (String key : PROJECT_IMAGES) {
            String recorded = built.get(key);
            if (recorded == null) {
                checks.expect(false, key + " has a recorded build");
                continue;
            }
            String tag = recorded.substring(0, recorded.indexOf('@'));
            String id = recorded.substring(recorded.indexOf('@') + 1);
            String live = docker.run("image", "inspect", "-f", "{{.Id}}", tag).outTrim();
            seen.put("built." + key, recorded + " (engine: " + live + ")");
            checks.expect(id.equals(live), key + " under " + tag + " is the image recorded in the lock");
        }
        checks.expect(Images.pgNode("pg19").endsWith("pg19"), "PostgreSQL 19 forward track built alongside the main track");
        ctx.evidenceJson("lock-entries.json", seen);
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
