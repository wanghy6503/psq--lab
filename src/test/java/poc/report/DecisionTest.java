package poc.report;

import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

public class DecisionTest {

    private static Rollup.Result rollup(Path root, List<Catalog.ScenarioSpec> specs, Set<String> implemented) {
        return Rollup.of(Fixtures.catalog(specs), Fixtures.load(root), implemented);
    }

    @Test
    public void aSafetyCounterExampleInTheNewestEvidenceVetoesAdoption() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-1", "TXN-03", "TXN-03", "FAIL", "LAB", "2026-12-08T10:00:00Z",
                List.of("acknowledged write lost"));

        Decision d = Decision.of(rollup(root, List.of(Fixtures.spec("TXN-03", "F4", "LAB")), Set.of("TXN-03")), List.of());

        assertThat(d.verdict()).isEqualTo(Decision.Verdict.NO_GO);
        assertThat(d.hardFailures()).hasSize(1);
        assertThat(d.hardFailures().getFirst().failures()).containsExactly("acknowledged write lost");
        assertThat(d.hardFailures().getFirst().scenario()).isEqualTo("TXN-03");
        assertThat(d.blocking()).extracting(Decision.Blocking::kind).contains("hard_failure");
    }

    @Test
    public void aSafetyCounterExampleThatALaterRunSupersededNoLongerVetoes() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-1", "TXN-03", "TXN-03", "FAIL", "LAB", "2026-12-08T10:00:00Z",
                List.of("acknowledged write lost"));
        Fixtures.result(root, "run-2", "TXN-03", "TXN-03", "PASS", "LAB", "2026-12-08T11:00:00Z");

        Decision d = Decision.of(rollup(root, List.of(Fixtures.spec("TXN-03", "F4", "LAB")), Set.of("TXN-03")), List.of());

        assertThat(d.verdict()).isEqualTo(Decision.Verdict.GO);
        assertThat(d.hardFailures()).isEmpty();
    }

    @Test
    public void missingEvidenceCannotProduceGo() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-1", "SEC-01", "SEC-01", "PASS", "LAB", "2026-12-08T10:00:00Z");

        Decision d = Decision.of(rollup(root, List.of(
                Fixtures.spec("SEC-01", "N6", "LAB"),
                Fixtures.spec("SEC-02", "N6", "LAB"),
                Fixtures.spec("AUD-01", "N6", "LAB")), Set.of("SEC-01", "SEC-02")), List.of());

        assertThat(d.verdict()).isEqualTo(Decision.Verdict.INCONCLUSIVE);
        assertThat(d.blocking()).extracting(Decision.Blocking::kind)
                .containsExactlyInAnyOrder("not_run", "not_implemented");
        assertThat(d.blocking()).extracting(Decision.Blocking::id)
                .containsExactlyInAnyOrder("SEC-02", "AUD-01");
    }

    @Test
    public void aBlockedScenarioCannotProduceGo() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-1", "NET-01", "NET-01", "BLOCKED", "LAB", "2026-12-08T10:00:00Z");

        Decision d = Decision.of(rollup(root, List.of(Fixtures.spec("NET-01", "N2", "HOST", "S")), Set.of("NET-01")), List.of());

        assertThat(d.verdict()).isEqualTo(Decision.Verdict.INCONCLUSIVE);
        assertThat(d.blocking()).singleElement().extracting(Decision.Blocking::kind).isEqualTo("scenario_blocked");
    }

    @Test
    public void aPassWaitingForHostGradeEvidenceCannotProduceGo() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-1", "PERF-02", "PERF-02", "PASS", "LAB", "2026-12-08T10:00:00Z");

        Decision d = Decision.of(rollup(root, List.of(Fixtures.spec("PERF-02", "N12", "HOST")), Set.of("PERF-02")), List.of());

        assertThat(d.verdict()).isEqualTo(Decision.Verdict.INCONCLUSIVE);
        assertThat(d.blocking()).singleElement().extracting(Decision.Blocking::kind).isEqualTo("awaiting_host");
    }

    @Test
    public void aFailWithoutASafetyCounterExampleBlocksButDoesNotVeto() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-1", "SEC-01", "SEC-01", "FAIL", "LAB", "2026-12-08T10:00:00Z");

        Decision d = Decision.of(rollup(root, List.of(Fixtures.spec("SEC-01", "N6", "LAB")), Set.of("SEC-01")), List.of());

        assertThat(d.verdict()).isEqualTo(Decision.Verdict.INCONCLUSIVE);
        assertThat(d.hardFailures()).isEmpty();
        assertThat(d.blocking()).singleElement().extracting(Decision.Blocking::kind).isEqualTo("scenario_fail");
    }

    @Test
    public void theLicenceGateBlocksOnItsOwn() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-1", "SEC-01", "SEC-01", "PASS", "LAB", "2026-12-08T10:00:00Z");

        Decision d = Decision.of(rollup(root, List.of(Fixtures.spec("SEC-01", "N6", "LAB")), Set.of("SEC-01")),
                List.of("Java dependency a:b:1 has licence [GPL-3.0]"));

        assertThat(d.verdict()).isEqualTo(Decision.Verdict.INCONCLUSIVE);
        assertThat(d.blocking()).singleElement().extracting(Decision.Blocking::kind).isEqualTo("license_gate");
    }

    @Test
    public void goNeedsEveryScenarioPassedAtItsOwnGradeAndACleanLicenceGate() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-1", "SEC-01", "SEC-01", "PASS", "LAB", "2026-12-08T10:00:00Z");
        Fixtures.result(root, "run-1", "HA-03", "HA-03", "PASS", "HOST", "2026-12-08T10:05:00Z");

        Decision d = Decision.of(rollup(root, List.of(
                Fixtures.spec("SEC-01", "N6", "LAB"),
                Fixtures.spec("HA-03", "N1", "HOST")), Set.of("SEC-01", "HA-03")), List.of());

        assertThat(d.verdict()).isEqualTo(Decision.Verdict.GO);
        assertThat(d.blocking()).isEmpty();
    }

    @Test
    public void everyBlockingKindIsReportedNotOnlyTheFirst() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-1", "SEC-01", "SEC-01", "FAIL", "LAB", "2026-12-08T10:00:00Z");
        Fixtures.result(root, "run-1", "NET-01", "NET-01", "BLOCKED", "LAB", "2026-12-08T10:05:00Z");
        Fixtures.result(root, "run-1", "PERF-02", "PERF-02", "PASS", "LAB", "2026-12-08T10:10:00Z");

        Decision d = Decision.of(rollup(root, List.of(
                Fixtures.spec("SEC-01", "N6", "LAB"),
                Fixtures.spec("NET-01", "N2", "HOST", "S"),
                Fixtures.spec("PERF-02", "N12", "HOST"),
                Fixtures.spec("UPG-01", "N10", "LAB")), Set.of("SEC-01", "NET-01", "PERF-02")),
                List.of("vulnerability scan failed"));

        assertThat(d.verdict()).isEqualTo(Decision.Verdict.INCONCLUSIVE);
        assertThat(d.blocking()).extracting(Decision.Blocking::kind)
                .containsExactlyInAnyOrder("scenario_fail", "scenario_blocked", "awaiting_host",
                        "not_implemented", "license_gate");
    }
}
