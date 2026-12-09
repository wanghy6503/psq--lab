package poc.cli;

import com.zaxxer.hikari.HikariDataSource;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import poc.datagen.DatasetSpec;
import poc.datagen.Datasets;
import poc.datagen.VerifyResult;
import poc.db.Db;
import poc.db.Migrations;
import poc.infra.Cluster;
import poc.infra.Json;
import poc.scenario.Runner;
import poc.scenario.ScenarioRegistry;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;

/**
 * Repeatability check: the whole deployment is destroyed and rebuilt from nothing several times,
 * and the same scenarios must reach the same verdicts every time.
 */
@Command(name = "cycle", description = "Repeat destroy -> up -> migrate -> load -> scenarios and compare verdicts across cycles.")
final class CycleCmd implements Callable<Integer> {

    @CommandLine.Spec
    CommandLine.Model.CommandSpec spec;
    @Option(names = "--count", defaultValue = "3", description = "Number of cycles. Default: ${DEFAULT-VALUE}")
    int count;
    @Option(names = "--scenario", split = ",", description = "Scenario ids run in every cycle.")
    List<String> scenarios;
    @Option(names = "--suite", split = ",", description = "Suites run in every cycle.")
    List<String> suites;
    @Option(names = "--confirm", required = true, description = "Required: every cycle deletes all data.")
    boolean confirm;

    @Override
    public Integer call() throws Exception {
        Main root = (Main) spec.parent().userObject();
        List<String> ids = new ArrayList<>();
        if (scenarios != null) {
            ids.addAll(scenarios);
        }
        if (suites != null) {
            suites.forEach(s -> ids.addAll(ScenarioRegistry.suite(s)));
        }
        Instant start = Instant.now();
        Path dir = root.homeRef().workDir("cycles/" + start.toString().replace(':', '-'));
        List<Map<String, Object>> cycles = new ArrayList<>();
        Map<String, List<String>> verdicts = new TreeMap<>();
        for (int i = 1; i <= count; i++) {
            Main.log("cycle " + i + "/" + count + ": destroy");
            Cluster c = root.cluster();
            Map<String, Object> cyc = new LinkedHashMap<>();
            cyc.put("cycle", i);
            Instant t0 = Instant.now();
            c.destroy();
            Main.log("cycle " + i + ": up");
            c = root.cluster();
            c.up(List.of(c.inventory().primarySite()));
            cyc.put("up_s", Duration.between(t0, Instant.now()).toSeconds());
            List<String> hosts = c.inventory().names(c.inventory().primarySite(), "pg");
            cyc.put("migrations", Migrations.migrate(hosts, root.homeRef().project("db/migration")).migrationsExecuted);
            Migrations.setPasswords(hosts);
            DatasetSpec ds = DatasetSpec.oracle(20261207L).withComparisonModels(true);
            Path data = root.homeRef().workDir("datasets/" + ds.datasetId());
            if (!Files.exists(data.resolve(Datasets.MANIFEST_FILE))) {
                Datasets.generate(ds, data, 4);
            }
            try (HikariDataSource load = Db.pool(hosts, Db.DATABASE, "ecif_loader", 5, "cycle-load");
                 HikariDataSource ro = Db.pool(hosts, Db.DATABASE, "ecif_ro", 2, "cycle-verify")) {
                cyc.put("dataset_rows", Datasets.load(ds, data, load, 4).rowsCopied());
                VerifyResult v = Datasets.verify(ds, data, ro);
                cyc.put("dataset_matched", v.matched());
            }
            Runner.Outcome o = new Runner(root.homeRef(), c, root.faults(c), Main::log).run(ids, 1);
            cyc.put("run_id", o.runId());
            Map<String, String> vs = new LinkedHashMap<>();
            o.results().forEach(r -> {
                vs.put((String) r.get("scenario"), (String) r.get("verdict"));
                verdicts.computeIfAbsent((String) r.get("scenario"), k -> new ArrayList<>()).add((String) r.get("verdict"));
            });
            cyc.put("verdicts", vs);
            cyc.put("duration_s", Duration.between(t0, Instant.now()).toSeconds());
            cycles.add(cyc);
            Json.writeFile(dir.resolve("cycle-" + i + ".json"), cyc);
        }
        boolean consistent = verdicts.values().stream().allMatch(l -> l.stream().distinct().count() == 1)
                && cycles.stream().allMatch(cy -> Boolean.TRUE.equals(cy.get("dataset_matched")));
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("cycles", cycles);
        summary.put("verdicts_by_scenario", verdicts);
        summary.put("consistent", consistent);
        summary.put("all_pass", verdicts.values().stream().allMatch(l -> l.stream().allMatch("PASS"::equals)));
        Json.writeFile(dir.resolve("cycle-summary.json"), summary);
        Path out = root.homeRef().exportDir("cycles");
        if (out != null) {
            Json.writeFile(out.resolve(dir.getFileName() + "-summary.json"), summary);
        }
        System.out.println(Json.write(Map.of("verdicts_by_scenario", verdicts, "consistent", consistent)));
        Main.log("repeatability " + (consistent ? "consistent" : "INCONSISTENT") + " across " + count + " cycles");
        return consistent ? 0 : 1;
    }
}
