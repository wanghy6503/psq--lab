package poc.report;

import poc.infra.Home;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Builds the readiness report from what is already on disk.
 *
 * <p>Nothing here touches a deployment: the command reads the catalog and the evidence previous
 * runs left behind, so it can be run at any time, including after the cluster is gone.
 */
public final class Reports {

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss'Z'").withZone(ZoneOffset.UTC);

    public record Output(Path directory, Decision decision, Rollup.Result rollup, int recordedResults) {
    }

    private Reports() {
    }

    public static Output generate(Home home, Set<String> implementedIds) {
        Instant now = Instant.now();
        Catalog catalog = Catalog.load(home.project("catalog/requirements.csv"), home.project("catalog/scenarios.csv"));

        Path project = home.project().toAbsolutePath().normalize();
        List<RunResult> results = RunResult.loadAll(runRoots(home), project);
        Rollup.Result rollup = Rollup.of(catalog, results, implementedIds);

        Optional<Environment.DoctorEvidence> doctor = firstPresent(
                () -> Environment.doctor(home.project("out/doctor"), project),
                () -> Environment.doctor(home.workDir("doctor"), project));
        Optional<Environment.LicenceEvidence> licences = firstPresent(
                () -> Environment.licences(home.project("out/licenses"), project),
                () -> Environment.licences(home.workDir("licenses"), project));

        Decision decision = Decision.of(rollup, licences.map(Environment.LicenceEvidence::blocking).orElseGet(
                () -> List.of("尚未執行授權與 CVE 閘門，供應鏈狀態未經證實")));

        Path dir = outputDir(home, STAMP.format(now));
        ReportWriter.write(dir, new ReportWriter.Input(now, catalog, rollup, decision, results,
                doctor, licences, depth(project, dir)));
        return new Output(dir, decision, rollup, results.size());
    }

    private static List<Path> runRoots(Home home) {
        List<Path> roots = new ArrayList<>();
        roots.add(home.project("out/runs"));
        roots.add(home.workDir("runs"));
        return roots;
    }

    private static Path outputDir(Home home, String stamp) {
        Path exported = home.exportDir("reports");
        Path dir = exported != null ? exported.resolve(stamp) : home.workDir("reports/" + stamp);
        try {
            Files.createDirectories(dir);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return dir;
    }

    /** How far the report directory sits below the project root, for links back to catalog and docs. */
    private static int depth(Path project, Path dir) {
        Path abs = dir.toAbsolutePath().normalize();
        return abs.startsWith(project) ? project.relativize(abs).getNameCount() : 0;
    }

    @SafeVarargs
    private static <T> Optional<T> firstPresent(java.util.function.Supplier<Optional<T>>... sources) {
        for (java.util.function.Supplier<Optional<T>> s : sources) {
            Optional<T> v = s.get();
            if (v.isPresent()) {
                return v;
            }
        }
        return Optional.empty();
    }
}
