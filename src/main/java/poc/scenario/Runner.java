package poc.scenario;

import poc.fault.FaultInjector;
import poc.infra.Cluster;
import poc.infra.Home;
import poc.infra.Json;
import poc.infra.Proc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Runs scenarios, writes one result.json per scenario and a summary per run. */
public final class Runner {

    private static final DateTimeFormatter RUN_ID = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private final Home home;
    private final Cluster cluster;
    private final FaultInjector faults;
    private final Consumer<String> log;

    public Runner(Home home, Cluster cluster, FaultInjector faults, Consumer<String> log) {
        this.home = home;
        this.cluster = cluster;
        this.faults = faults;
        this.log = log;
    }

    public record Outcome(String runId, Path dir, List<Map<String, Object>> results) {
        public boolean allPassed() {
            return results.stream().allMatch(r -> "PASS".equals(r.get("verdict")));
        }
    }

    public Outcome run(List<String> ids, int repeat) {
        // Every id is resolved before anything runs, so a typo cannot cut a run short half-way.
        ids.forEach(ScenarioRegistry::get);
        String runId = RUN_ID.format(Instant.now()) + "-" + cluster.inventory().name();
        Path runDir = home.workDir("runs/" + runId);
        List<Map<String, Object>> results = new ArrayList<>();
        for (String id : ids) {
            for (int i = 1; i <= repeat; i++) {
                String dirName = repeat == 1 ? id : id + "-r" + i;
                results.add(runOne(id, runDir.resolve(dirName)));
            }
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("run_id", runId);
        summary.put("inventory", cluster.inventory().name());
        summary.put("evidence_grade", cluster.inventory().evidenceGrade());
        summary.put("results", results);
        Json.writeFile(runDir.resolve("summary.json"), summary);
        export(runDir, runId);
        return new Outcome(runId, runDir, results);
    }

    private Map<String, Object> runOne(String id, Path dir) {
        try {
            Files.createDirectories(dir);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        ScenarioContext ctx = new ScenarioContext(home, cluster, faults, dir, m -> log.accept("[" + id + "] " + m));
        Instant start = Instant.now();
        Verdict verdict;
        String error = null;
        Scenario s = ScenarioRegistry.get(id).factory().get();
        boolean prepared = false;
        try {
            ctx.log("prepare");
            s.prepare(ctx);
            prepared = true;
            ctx.log("execute");
            s.execute(ctx);
            ctx.log("verify");
            verdict = s.verify(ctx);
        } catch (Exception | AssertionError e) {
            error = e.toString();
            verdict = Verdict.fail("exception: " + e.getMessage());
            ctx.evidence("exception.txt", stackTrace(e));
        } finally {
            try {
                ctx.log("cleanup");
                s.cleanup(ctx);
            } catch (Exception e) {
                ctx.evidence("cleanup-exception.txt", stackTrace(e));
                error = (error == null ? "" : error + "; ") + "cleanup: " + e;
            }
            List<String> leftover = faults.recover();
            if (!leftover.isEmpty()) {
                ctx.evidence("recovered-faults.txt", String.join("\n", leftover));
            }
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("scenario", id);
        r.put("verdict", verdict.status().name());
        r.put("reason", verdict.reason());
        r.put("hard_failures", verdict.hardFailures());
        r.put("evidence_grade", cluster.inventory().evidenceGrade());
        r.put("inventory", cluster.inventory().name());
        r.put("prepared", prepared);
        r.put("started", start.toString());
        r.put("finished", Instant.now().toString());
        r.put("duration_s", Duration.between(start, Instant.now()).toSeconds());
        r.put("metrics", ctx.metrics());
        if (error != null) {
            r.put("error", error);
        }
        try (var files = Files.list(dir)) {
            r.put("evidence", files.map(p -> p.getFileName().toString()).sorted().toList());
        } catch (java.io.IOException e) {
            r.put("evidence", List.of());
        }
        Json.writeFile(dir.resolve("result.json"), r);
        log.accept("[" + id + "] " + verdict.status() + " - " + verdict.reason());
        return r;
    }

    private void export(Path runDir, String runId) {
        Path target = home.exportDir("runs");
        if (target == null) {
            return;
        }
        Proc.run(List.of("cp", "-r", runDir.toString(), target.resolve(runId).toString()), Duration.ofMinutes(2));
        log.accept("evidence exported to out/runs/" + runId);
    }

    private static String stackTrace(Throwable e) {
        java.io.StringWriter sw = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(sw));
        return sw.toString();
    }
}
