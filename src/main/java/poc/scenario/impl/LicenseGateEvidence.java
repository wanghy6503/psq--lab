package poc.scenario.impl;

import com.fasterxml.jackson.databind.JsonNode;
import poc.infra.Json;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Judges the most recent licence and vulnerability gate run. It must be newer than the last image
 * build recorded in the version lock, confirm every selected component from an actual licence text,
 * keep every Java dependency in class A, and leave nothing blocking.
 */
public final class LicenseGateEvidence implements Scenario {

    private final Checks checks = new Checks();

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        Path dir = ctx.home().workDir("licenses");
        Path latest;
        try (Stream<Path> s = Files.list(dir)) {
            latest = s.filter(p -> Files.exists(p.resolve("license-report.json")))
                    .max(Comparator.comparing(p -> p.getFileName().toString())).orElse(null);
        }
        if (latest == null) {
            checks.expect(false, "a licence gate report exists (run `poc licenses check`)");
            return;
        }
        Path report = latest.resolve("license-report.json");
        ctx.metric("report", latest.getFileName().toString());
        long reportTime = Files.getLastModifiedTime(report).toMillis();
        long lockTime = Files.getLastModifiedTime(ctx.home().project("versions.lock.yaml")).toMillis();
        checks.expect(reportTime >= lockTime, "gate report is newer than the last recorded image build");

        JsonNode r = Json.parse(Files.readString(report));
        List<String> unconfirmed = new ArrayList<>();
        r.path("components").forEach(c -> {
            if (!c.path("confirmed").asBoolean()) {
                unconfirmed.add(c.path("component").asText());
            }
        });
        checks.expect(r.path("components").size() > 0 && unconfirmed.isEmpty(),
                r.path("components").size() + " selected components confirmed from licence texts" + (unconfirmed.isEmpty() ? "" : " (not: " + unconfirmed + ")"));
        List<String> notA = new ArrayList<>();
        r.path("java").path("components").forEach(c -> {
            if (!"A".equals(c.path("class").asText())) {
                notA.add(c.path("component").asText());
            }
        });
        checks.expect(r.path("java").path("count").asInt() > 0 && notA.isEmpty(),
                r.path("java").path("count").asInt() + " Java dependencies, all class A" + (notA.isEmpty() ? "" : " (not: " + notA + ")"));
        checks.expect(r.has("images"), "image SBOMs and vulnerability scans included");
        List<String> blocking = new ArrayList<>();
        r.path("blocking").forEach(b -> blocking.add(b.asText()));
        ctx.metric("blocking", blocking);
        checks.expect(blocking.isEmpty(), "nothing blocking in the gate" + (blocking.isEmpty() ? "" : ": " + blocking));
        Files.copy(report, ctx.evidenceDir().resolve("license-report.json"));
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
