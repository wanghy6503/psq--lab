package poc.cli;

import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParentCommand;
import poc.fault.DockerFaultInjector;
import poc.infra.Cluster;
import poc.infra.Docker;
import poc.infra.Doctor;
import poc.infra.Home;
import poc.infra.Images;
import poc.infra.Json;
import poc.infra.LicenseGate;
import poc.infra.Pgbackrest;
import poc.infra.Pki;
import poc.infra.Proc;
import poc.infra.VersionsLock;
import poc.db.Migrations;
import poc.inventory.Inventory;
import poc.scenario.Runner;
import poc.scenario.ScenarioRegistry;

import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/** Entry point of the {@code poc} control CLI. */
@Command(name = "poc", mixinStandardHelpOptions = true, version = "poc 0.1.0",
        description = "Community PostgreSQL production-readiness proof of concept: deploy, break, verify, report.",
        subcommands = {Main.DoctorCmd.class, Main.ImagesCmd.class, Main.LicensesCmd.class, Main.CertsCmd.class, Main.ClusterCmd.class,
                Main.BackupCmd.class, Main.DbCmd.class, DatasetCmd.class, Main.RunCmd.class, Main.RecoverCmd.class, CycleCmd.class, DrCmd.class, ReportCmd.class})
public final class Main {

    @Option(names = {"-i", "--inventory"}, defaultValue = "inventory/local-min.yaml",
            description = "Inventory file, relative to the project home. Default: ${DEFAULT-VALUE}", scope = CommandLine.ScopeType.INHERIT)
    String inventory;

    private final Home home = Home.detect();

    public static void main(String[] args) {
        System.exit(new CommandLine(new Main()).setExecutionExceptionHandler((ex, cmd, parse) -> {
            log("ERROR " + ex.getMessage());
            if (System.getenv("POC_DEBUG") != null) {
                ex.printStackTrace();
            }
            return 2;
        }).execute(args));
    }

    static void log(String msg) {
        System.err.println(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + " " + msg);
    }

    Inventory inv() {
        Path p = Path.of(inventory).isAbsolute() ? Path.of(inventory) : home.project(inventory);
        return Inventory.load(p);
    }

    Home homeRef() {
        return home;
    }

    VersionsLock lock() {
        return VersionsLock.load(home);
    }

    Cluster cluster() {
        return new Cluster(home, inv(), lock(), Docker.local(), Main::log);
    }

    DockerFaultInjector faults(Cluster c) {
        return new DockerFaultInjector(n -> c.docker(c.inventory().node(n)), home.work("faults/undo.jsonl"));
    }

    // ------------------------------------------------------------------ doctor

    @Command(name = "doctor", description = "Check tool chain, engine resources and kernel capabilities.")
    static final class DoctorCmd implements Callable<Integer> {
        @ParentCommand
        Main root;

        @Override
        public Integer call() {
            Doctor d = new Doctor(Docker.local(), root.inv());
            Map<String, Object> facts = d.run();
            d.checks().forEach(c -> System.out.printf("%-12s %-32s %s%n", c.status(), c.name(), c.detail()));
            String name = "doctor-" + java.time.Instant.now().toString().replace(':', '-') + ".json";
            Json.writeFile(root.home.work("doctor/" + name), facts);
            Path out = root.home.exportDir("doctor");
            if (out != null) {
                Json.writeFile(out.resolve(name), facts);
            }
            log("doctor " + (d.passed() ? "passed" : "FAILED") + "; evidence " + name);
            return d.passed() ? 0 : 1;
        }
    }

    // ------------------------------------------------------------------ images

    @Command(name = "images", description = "Build project images.", subcommands = {ImagesBuild.class})
    static final class ImagesCmd {
    }

    @Command(name = "build", description = "Build images from the locked versions and record their ids.")
    static final class ImagesBuild implements Callable<Integer> {
        @CommandLine.Spec
        CommandLine.Model.CommandSpec spec;
        @Option(names = "--track", split = ",", description = "PostgreSQL tracks to build (default: the inventory track).")
        List<String> tracks;
        @Option(names = "--only", split = ",", description = "Build only these image keys (e.g. pg-node-pg18,repo,tools).")
        List<String> only;

        @Override
        public Integer call() {
            Main root = (Main) spec.parent().parent().userObject();
            VersionsLock lock = root.lock();
            Images images = new Images(root.home, lock, Docker.local());
            List<String> t = tracks != null ? tracks : List.of(root.inv().track());
            Map<String, String> built = new LinkedHashMap<>(lock.builtImages());
            for (Images.Spec s : images.specs(t)) {
                if (only != null && !only.contains(s.key())) {
                    continue;
                }
                log("building " + s.tag());
                String id = images.build(s);
                built.put(s.key(), s.tag() + "@" + id);
                // Recorded after every image so a later failure keeps the ids of those already built.
                lock.writeBuiltImages(built);
                log("built " + s.tag() + " " + id);
            }
            return 0;
        }
    }

    // ------------------------------------------------------------------ licenses

    @Command(name = "licenses", description = "Licence and vulnerability gate.", subcommands = {LicensesCheck.class})
    static final class LicensesCmd {
    }

    @Command(name = "check", description = "Confirm component licences from artifacts, gate Java dependencies, inventory image SBOMs, scan CVEs.")
    static final class LicensesCheck implements Callable<Integer> {
        @CommandLine.Spec
        CommandLine.Model.CommandSpec spec;
        @Option(names = "--skip-scan", description = "Skip image SBOM and vulnerability scanning.")
        boolean skipScan;

        @Override
        public Integer call() throws Exception {
            Main root = (Main) spec.parent().parent().userObject();
            String track = root.inv().track();
            LicenseGate gate = new LicenseGate(root.home, root.lock(), Docker.local(), Main::log);
            String stamp = java.time.Instant.now().toString().replace(':', '-');
            Path dir = root.home.workDir("licenses/" + stamp);
            Map<String, Object> report = new LinkedHashMap<>();
            log("confirming component licences from artifacts");
            report.put("components", gate.components(track));
            log("gating Java dependencies");
            report.put("java", gate.java(root.home.project("build/reports/cyclonedx-direct/bom.json")));
            if (!skipScan) {
                List<String> waived = new ArrayList<>();
                Json.readYaml(root.home.project("licenses/cve-waivers.yaml")).path("waivers")
                        .forEach(w -> waived.add(w.path("id").asText()));
                Map<String, Object> images = new LinkedHashMap<>();
                for (String key : List.of("pg-node", "repo", "pgbouncer", "tools", "harness")) {
                    String img = gate.image(key, track);
                    log("SBOM and vulnerability scan of " + img);
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("sbom", gate.imageSbom(img, dir.resolve(key + ".cdx.json")));
                    m.put("vulnerabilities", gate.vulnerabilities(img, dir.resolve(key + ".trivy.json"), waived));
                    images.put(img, m);
                }
                report.put("images", images);
            }
            report.put("blocking", gate.blocking());
            Json.writeFile(dir.resolve("license-report.json"), report);
            Path out = root.home.exportDir("licenses");
            if (out != null) {
                Proc.run(List.of("cp", "-r", dir.toString(), out.resolve(stamp).toString()), java.time.Duration.ofMinutes(1));
            }
            gate.blocking().forEach(b -> System.out.println("BLOCKING " + b));
            log("licence gate " + (gate.blocking().isEmpty() ? "passed" : "FAILED") + "; report licenses/" + stamp);
            return gate.blocking().isEmpty() ? 0 : 1;
        }
    }

    // ------------------------------------------------------------------ certs

    @Command(name = "certs", description = "Certificates and credentials.", subcommands = {CertsIssue.class})
    static final class CertsCmd {
    }

    @Command(name = "issue", description = "Issue the private CA, node certificates and credentials (idempotent).")
    static final class CertsIssue implements Callable<Integer> {
        @CommandLine.Spec
        CommandLine.Model.CommandSpec spec;

        @Override
        public Integer call() {
            Main root = (Main) spec.parent().parent().userObject();
            System.out.println(new Pki(root.inv(), Docker.local()).issue());
            return 0;
        }
    }

    // ------------------------------------------------------------------ cluster

    @Command(name = "cluster", description = "Deployment lifecycle.",
            subcommands = {ClusterUp.class, ClusterStatus.class, ClusterConfigure.class, ClusterMonitoring.class, ClusterDown.class, ClusterDestroy.class})
    static final class ClusterCmd {
    }

    abstract static class ClusterSub implements Callable<Integer> {
        @CommandLine.Spec
        CommandLine.Model.CommandSpec spec;

        Main root() {
            return (Main) spec.parent().parent().userObject();
        }
    }

    @Command(name = "up", description = "Create networks, certificates and bring every primary site up.")
    static final class ClusterUp extends ClusterSub {
        @Option(names = "--site", split = ",", description = "Sites to bring up (default: all).")
        List<String> sites;

        @Override
        public Integer call() {
            Cluster c = root().cluster();
            c.up(sites != null ? sites : new ArrayList<>(c.inventory().sites().keySet()));
            System.out.println(Json.write(c.status()));
            return 0;
        }
    }

    @Command(name = "status", description = "Container states, Patroni members and etcd health.")
    static final class ClusterStatus extends ClusterSub {
        @Override
        public Integer call() {
            Cluster c = root().cluster();
            c.prepareEngine();
            System.out.println(Json.write(c.status()));
            return 0;
        }
    }

    @Command(name = "configure", description = "Apply inventory-derived parameters to the DCS and restart where needed.")
    static final class ClusterConfigure extends ClusterSub {
        @Option(names = "--site", description = "Site (default: the primary site).")
        String site;

        @Override
        public Integer call() {
            Cluster c = root().cluster();
            c.prepareEngine();
            c.configure(site != null ? site : c.inventory().primarySite());
            return 0;
        }
    }

    @Command(name = "monitoring", description = "Regenerate scrape targets and monitoring configuration, then (re)start monitoring.")
    static final class ClusterMonitoring extends ClusterSub {
        @Override
        public Integer call() {
            Cluster c = root().cluster();
            c.prepareEngine();
            c.upMonitoring();
            return 0;
        }
    }

    @Command(name = "down", description = "Stop every container; keep data, certificates and credentials.")
    static final class ClusterDown extends ClusterSub {
        @Override
        public Integer call() {
            root().cluster().down();
            return 0;
        }
    }

    @Command(name = "destroy", description = "Remove containers, data, certificates, credentials and networks.")
    static final class ClusterDestroy extends ClusterSub {
        @Option(names = "--confirm", required = true, description = "Required: confirms that all data is deleted.")
        boolean confirm;

        @Override
        public Integer call() {
            root().cluster().destroy();
            log("deployment destroyed");
            return 0;
        }
    }

    // ------------------------------------------------------------------ backup

    @Command(name = "backup", description = "pgBackRest operations.", subcommands = {BackupTake.class, BackupRestoreCheck.class})
    static final class BackupCmd {
    }

    @Command(name = "take", aliases = "full", description = "Take a backup on the primary site repository.")
    static final class BackupTake extends ClusterSub {
        @Option(names = "--type", defaultValue = "full", description = "full, diff or incr. Default: ${DEFAULT-VALUE}")
        String type;

        @Override
        public Integer call() {
            Cluster c = root().cluster();
            Inventory inv = c.inventory();
            String repo = inv.repoHost(inv.primarySite());
            Proc.Result r = new Pgbackrest(c.docker(inv.node(repo)), repo, inv.stanza()).backup(type);
            System.out.println(r.out() + r.err());
            return r.exit();
        }
    }

    @Command(name = "restore-check", description = "Back up, restore into an isolated instance and compare data (scenario REC-01).")
    static final class BackupRestoreCheck extends ClusterSub {
        @Override
        public Integer call() {
            Cluster c = root().cluster();
            c.prepareEngine();
            Runner.Outcome o = new Runner(root().home, c, root().faults(c), Main::log).run(List.of("REC-01"), 1);
            return o.allPassed() ? 0 : 1;
        }
    }

    // ------------------------------------------------------------------ db

    @Command(name = "db", description = "Schema operations.", subcommands = {DbMigrate.class})
    static final class DbCmd {
    }

    @Command(name = "migrate", description = "Apply versioned migrations to the primary site and set login role passwords.")
    static final class DbMigrate extends ClusterSub {
        @Override
        public Integer call() throws Exception {
            Cluster c = root().cluster();
            c.prepareEngine();
            List<String> hosts = c.inventory().names(c.inventory().primarySite(), "pg");
            var result = Migrations.migrate(hosts, root().home.project("db/migration"));
            log("migrations executed: " + result.migrationsExecuted + ", schema version " + result.targetSchemaVersion);
            Migrations.setPasswords(hosts);
            log("login role passwords set");
            return 0;
        }
    }

    // ------------------------------------------------------------------ run / recover

    @Command(name = "run", description = "Run scenarios or suites and record verdicts with evidence.")
    static final class RunCmd extends ClusterSub {
        @Option(names = "--scenario", split = ",", description = "Scenario ids.")
        List<String> scenarios;
        @Option(names = "--suite", split = ",", description = "Suite names.")
        List<String> suites;
        @Option(names = "--repeat", defaultValue = "1", description = "Repetitions per scenario. Default: ${DEFAULT-VALUE}")
        int repeat;

        @Override
        Main root() {
            return (Main) spec.parent().userObject();
        }

        @Override
        public Integer call() {
            List<String> ids = new ArrayList<>();
            if (scenarios != null) {
                ids.addAll(scenarios);
            }
            if (suites != null) {
                suites.forEach(s -> ids.addAll(ScenarioRegistry.suite(s)));
            }
            if (ids.isEmpty()) {
                throw new CommandLine.ParameterException(spec.commandLine(), "give --scenario or --suite; known: "
                        + ScenarioRegistry.all().keySet());
            }
            Cluster c = root().cluster();
            c.prepareEngine();
            Runner.Outcome o = new Runner(root().home, c, root().faults(c), Main::log).run(ids, repeat);
            o.results().forEach(r -> System.out.printf("%-10s %-8s %s%n", r.get("scenario"), r.get("verdict"), r.get("reason")));
            return o.allPassed() ? 0 : 1;
        }
    }

    @Command(name = "recover", description = "Undo every injected fault that is still recorded as active.")
    static final class RecoverCmd extends ClusterSub {
        @Override
        Main root() {
            return (Main) spec.parent().userObject();
        }

        @Override
        public Integer call() {
            Cluster c = root().cluster();
            List<String> done = root().faults(c).recover();
            done.forEach(System.out::println);
            log(done.isEmpty() ? "no active faults" : done.size() + " fault(s) undone");
            return 0;
        }
    }
}
