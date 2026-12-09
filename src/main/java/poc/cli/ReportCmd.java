package poc.cli;

import picocli.CommandLine;
import picocli.CommandLine.Command;
import poc.infra.Home;
import poc.report.Decision;
import poc.report.Reports;
import poc.scenario.ScenarioRegistry;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;

/** Builds the readiness report from recorded run evidence and the catalog. */
@Command(name = "report", description = "Coverage matrix, verdict roll-up and adoption decision from recorded evidence.")
final class ReportCmd implements Callable<Integer> {

    private static final int CONSOLE_BLOCKING_LIMIT = 15;

    @CommandLine.Spec
    CommandLine.Model.CommandSpec spec;

    @Override
    public Integer call() {
        Home home = ((Main) spec.parent().userObject()).homeRef();
        Reports.Output out = Reports.generate(home, ScenarioRegistry.all().keySet());

        Path shown = relativeToProject(home, out.directory());
        System.out.println("decision: " + out.decision().verdict() + " - " + out.decision().reason());
        out.rollup().statusCounts().forEach((status, count) -> {
            if (count > 0) {
                System.out.printf("%-16s %d%n", status, count);
            }
        });
        // The console shows enough to act on; decision.json carries the full list.
        List<Decision.Blocking> blocking = out.decision().blocking();
        blocking.stream().limit(CONSOLE_BLOCKING_LIMIT).forEach(b -> System.out.println("BLOCKING " + b.kind()
                + (b.id().isEmpty() ? "" : " " + b.id()) + ": " + b.detail()));
        if (blocking.size() > CONSOLE_BLOCKING_LIMIT) {
            System.out.println("... and " + (blocking.size() - CONSOLE_BLOCKING_LIMIT)
                    + " more; see decision.json for the full list");
        }
        Main.log("report written to " + shown + " from " + out.recordedResults() + " recorded result(s)");

        // A report always builds; the exit status carries the decision so a pipeline can gate on it.
        return out.decision().verdict() == Decision.Verdict.GO ? 0 : 1;
    }

    private static Path relativeToProject(Home home, Path dir) {
        Path project = home.project().toAbsolutePath().normalize();
        Path abs = dir.toAbsolutePath().normalize();
        return abs.startsWith(project) ? project.relativize(abs) : abs;
    }
}
