package poc.report;

import org.testng.annotations.Test;
import poc.report.Catalog.ScenarioSpec;
import poc.report.Rollup.RequirementState;
import poc.report.Rollup.ScenarioRollup;
import poc.report.Rollup.ScenarioStatus;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

public class RollupTest {

    @Test
    public void newestAttemptDecidesTheStatusWhileEveryAttemptIsStillCounted() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-1", "SEC-01", "SEC-01", "FAIL", "LAB", "2026-12-08T10:00:00Z");
        Fixtures.result(root, "run-2", "SEC-01", "SEC-01", "FAIL", "LAB", "2026-12-08T11:00:00Z");
        Fixtures.result(root, "run-3", "SEC-01", "SEC-01", "PASS", "LAB", "2026-12-08T12:00:00Z");

        Catalog catalog = Fixtures.catalog(List.of(Fixtures.spec("SEC-01", "N6", "LAB")));
        Rollup.Result r = Rollup.of(catalog, Fixtures.load(root), Set.of("SEC-01"));

        ScenarioRollup s = r.scenario("SEC-01");
        assertThat(s.status()).isEqualTo(ScenarioStatus.PASS);
        assertThat(s.attempts()).isEqualTo(3);
        assertThat(s.verdictCounts()).containsEntry("FAIL", 2).containsEntry("PASS", 1);
        assertThat(s.latest().runId()).isEqualTo("run-3");
    }

    @Test
    public void repetitionsInsideOneRunAreCountedAgainstThatRunOnly() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-old", "HA-03", "HA-03", "FAIL", "LAB", "2026-12-08T09:00:00Z");
        Fixtures.result(root, "run-new", "HA-03-r1", "HA-03", "PASS", "LAB", "2026-12-08T10:00:00Z");
        Fixtures.result(root, "run-new", "HA-03-r2", "HA-03", "FAIL", "LAB", "2026-12-08T10:10:00Z");
        Fixtures.result(root, "run-new", "HA-03-r3", "HA-03", "PASS", "LAB", "2026-12-08T10:20:00Z");
        Fixtures.result(root, "run-new", "HA-03-r4", "HA-03", "PASS", "LAB", "2026-12-08T10:30:00Z");
        Fixtures.result(root, "run-new", "HA-03-r5", "HA-03", "PASS", "LAB", "2026-12-08T10:40:00Z");

        Catalog catalog = Fixtures.catalog(List.of(Fixtures.spec("HA-03", "N1", "LAB")));
        ScenarioRollup s = Rollup.of(catalog, Fixtures.load(root), Set.of("HA-03")).scenario("HA-03");

        assertThat(s.status()).isEqualTo(ScenarioStatus.PASS);
        assertThat(s.latestRunAttempts()).isEqualTo(5);
        assertThat(s.latestRunPassed()).isEqualTo(4);
        assertThat(s.attempts()).isEqualTo(6);
    }

    @Test
    public void missingEvidenceSeparatesNotRunFromNotImplemented() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Catalog catalog = Fixtures.catalog(List.of(
                Fixtures.spec("REC-03", "N4", "LAB"),
                Fixtures.spec("UPG-01", "N10", "LAB")));

        Rollup.Result r = Rollup.of(catalog, Fixtures.load(root), Set.of("REC-03"));

        assertThat(r.scenario("REC-03").status()).isEqualTo(ScenarioStatus.NOT_RUN);
        assertThat(r.scenario("UPG-01").status()).isEqualTo(ScenarioStatus.NOT_IMPLEMENTED);
        assertThat(r.scenario("REC-03").latest()).isNull();
        assertThat(r.statusCounts()).containsEntry(ScenarioStatus.NOT_RUN, 1)
                .containsEntry(ScenarioStatus.NOT_IMPLEMENTED, 1)
                .containsEntry(ScenarioStatus.PASS, 0);
    }

    @Test
    public void aLaboratoryPassDoesNotSettleAScenarioWhoseConclusionNeedsAHost() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-1", "HA-03", "HA-03", "PASS", "LAB", "2026-12-08T10:00:00Z");

        Catalog catalog = Fixtures.catalog(List.of(Fixtures.spec("HA-03", "N1", "HOST")));
        Rollup.Result r = Rollup.of(catalog, Fixtures.load(root), Set.of("HA-03"));

        assertThat(r.scenario("HA-03").status()).isEqualTo(ScenarioStatus.PASS);
        assertThat(r.scenario("HA-03").awaitingHost()).isTrue();
        assertThat(r.requirements().getFirst().state()).isEqualTo(RequirementState.PENDING_HOST);
        assertThat(r.requirements().getFirst().notes()).hasSize(1);
        assertThat(r.requirements().getFirst().notes().getFirst()).contains("HOST");
    }

    @Test
    public void hostGradeEvidenceSettlesTheSameScenario() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-1", "HA-03", "HA-03", "PASS", "HOST", "2026-12-08T10:00:00Z");

        Catalog catalog = Fixtures.catalog(List.of(Fixtures.spec("HA-03", "N1", "HOST")));
        Rollup.Result r = Rollup.of(catalog, Fixtures.load(root), Set.of("HA-03"));

        assertThat(r.scenario("HA-03").awaitingHost()).isFalse();
        assertThat(r.requirements().getFirst().state()).isEqualTo(RequirementState.LAB_VERIFIED);
    }

    @Test
    public void everyScenarioPassingAtItsOwnGradeMakesTheRequirementVerified() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-1", "SEC-01", "SEC-01", "PASS", "LAB", "2026-12-08T10:00:00Z");
        Fixtures.result(root, "run-1", "SEC-02", "SEC-02", "PASS", "LAB", "2026-12-08T10:05:00Z");

        Catalog catalog = Fixtures.catalog(List.of(
                Fixtures.spec("SEC-01", "N6", "LAB"),
                Fixtures.spec("SEC-02", "N6", "LAB")));
        Rollup.Result r = Rollup.of(catalog, Fixtures.load(root), Set.of("SEC-01", "SEC-02"));

        assertThat(r.requirements().getFirst().state()).isEqualTo(RequirementState.LAB_VERIFIED);
        assertThat(r.requirements().getFirst().notes()).isEmpty();
    }

    @Test
    public void oneFailedScenarioOutweighsEverythingElseInItsRequirement() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-1", "SEC-01", "SEC-01", "PASS", "LAB", "2026-12-08T10:00:00Z");
        Fixtures.result(root, "run-1", "SEC-02", "SEC-02", "FAIL", "LAB", "2026-12-08T10:05:00Z");
        Fixtures.result(root, "run-1", "SEC-05", "SEC-05", "BLOCKED", "LAB", "2026-12-08T10:10:00Z");

        Catalog catalog = Fixtures.catalog(List.of(
                Fixtures.spec("SEC-01", "N6", "LAB"),
                Fixtures.spec("SEC-02", "N6", "LAB"),
                Fixtures.spec("SEC-05", "N6", "LAB")));
        Rollup.Result r = Rollup.of(catalog, Fixtures.load(root), Set.of("SEC-01", "SEC-02", "SEC-05"));

        assertThat(r.requirements().getFirst().state()).isEqualTo(RequirementState.FAIL);
        // The blocked scenario is still reported; the deciding state does not swallow the other notes.
        assertThat(r.requirements().getFirst().notes()).hasSize(2);
        assertThat(String.join(" ", r.requirements().getFirst().notes())).contains("SEC-02").contains("SEC-05");
    }

    @Test
    public void anythingUnfinishedOutranksAPassThatIsMerelyWaitingForAHost() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-1", "HA-03", "HA-03", "PASS", "LAB", "2026-12-08T10:00:00Z");

        Catalog catalog = Fixtures.catalog(List.of(
                Fixtures.spec("HA-03", "N1", "HOST"),
                Fixtures.spec("HA-09", "N1", "HOST")));
        Rollup.Result r = Rollup.of(catalog, Fixtures.load(root), Set.of("HA-03", "HA-09"));

        assertThat(r.requirements().getFirst().state()).isEqualTo(RequirementState.INCOMPLETE);
        assertThat(String.join(" ", r.requirements().getFirst().notes()))
                .contains("HA-09").contains("HA-03");
    }

    @Test
    public void resultsForScenariosOutsideTheCatalogAreReportedSeparately() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-1", "SEC-01", "SEC-01", "PASS", "LAB", "2026-12-08T10:00:00Z");
        Fixtures.result(root, "run-1", "XYZ-99", "XYZ-99", "PASS", "LAB", "2026-12-08T10:05:00Z");

        Catalog catalog = Fixtures.catalog(List.of(Fixtures.spec("SEC-01", "N6", "LAB")));
        Rollup.Result r = Rollup.of(catalog, Fixtures.load(root), Set.of("SEC-01"));

        assertThat(r.scenarios()).hasSize(1);
        assertThat(r.uncatalogued()).hasSize(1);
        assertThat(r.uncatalogued().getFirst().scenario()).isEqualTo("XYZ-99");
    }

    @Test
    public void anUnknownVerdictIsTreatedAsInconclusiveRatherThanAsAPass() throws Exception {
        Path root = Files.createTempDirectory("runs");
        Fixtures.result(root, "run-1", "SEC-01", "SEC-01", "SOMETHING_NEW", "LAB", "2026-12-08T10:00:00Z");

        Catalog catalog = Fixtures.catalog(List.of(Fixtures.spec("SEC-01", "N6", "LAB")));
        Rollup.Result r = Rollup.of(catalog, Fixtures.load(root), Set.of("SEC-01"));

        assertThat(r.scenario("SEC-01").status()).isEqualTo(ScenarioStatus.INCONCLUSIVE);
    }

    @Test
    public void theSameRunExportedTwiceIsCountedOnce() throws Exception {
        Path exported = Files.createTempDirectory("out-runs");
        Path work = Files.createTempDirectory("work-runs");
        Fixtures.result(exported, "run-1", "SEC-01", "SEC-01", "PASS", "LAB", "2026-12-08T10:00:00Z");
        Fixtures.result(work, "run-1", "SEC-01", "SEC-01", "PASS", "LAB", "2026-12-08T10:00:00Z");

        List<RunResult> results = RunResult.loadAll(List.of(exported, work), exported);

        assertThat(results).hasSize(1);
        assertThat(results.getFirst().resultPath()).isEqualTo("run-1/SEC-01/result.json");
    }

    @Test
    public void phaseAndTitleSurviveTheCatalogRoundTrip() throws Exception {
        Path dir = Files.createTempDirectory("catalog");
        Path requirements = dir.resolve("requirements.csv");
        Path scenarios = dir.resolve("scenarios.csv");
        Files.writeString(requirements, """
                id,name,community_approach,environment,gap_or_limit,scenario_ids
                N1,站內自動 failover,Patroni＋etcd,L 機制／S 主機級,"本機只能驗機制, 不能下主機級結論",HA-03;HA-05
                """);
        Files.writeString(scenarios, """
                id,title,requirement_id,category,priority,phase,min_environment,max_evidence_grade,source,precondition,action,assertion,evidence,cleanup
                HA-03,"停止 primary, 自動選主",N1,HA,P0,1,L,HOST,existing,前置,動作,斷言,證據,清理
                HA-05,同步候選減少,N1,HA,P0,3,L,LAB,existing,前置,動作,斷言,證據,清理
                """);

        Catalog c = Catalog.load(requirements, scenarios);

        assertThat(c.requirements()).hasSize(1);
        assertThat(c.requirements().getFirst().scenarioIds()).containsExactly("HA-03", "HA-05");
        assertThat(c.requirements().getFirst().gapOrLimit()).isEqualTo("本機只能驗機制, 不能下主機級結論");
        ScenarioSpec ha03 = c.byId().get("HA-03");
        assertThat(ha03.title()).isEqualTo("停止 primary, 自動選主");
        assertThat(ha03.phase()).isEqualTo(1);
        assertThat(ha03.needsHostEvidence()).isTrue();
        assertThat(c.byId().get("HA-05").needsHostEvidence()).isFalse();
        assertThat(c.scenariosOf("N1")).hasSize(2);
    }
}
