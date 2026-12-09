package poc.scenario;

import poc.scenario.impl.AlertFiring;
import poc.scenario.impl.AllStandbysLost;
import poc.scenario.impl.AuditCoverage;
import poc.scenario.impl.ArchiveOutage;
import poc.scenario.impl.BackupRestoreCheck;
import poc.scenario.impl.ConnectionBudget;
import poc.scenario.impl.DcsIsolationFencing;
import poc.scenario.impl.DcsQuorumLoss;
import poc.scenario.impl.EnvironmentBaseline;
import poc.scenario.impl.FormerPrimaryRejoin;
import poc.scenario.impl.IntegrityChecks;
import poc.scenario.impl.LicenseGateEvidence;
import poc.scenario.impl.MonitoringCoverage;
import poc.scenario.impl.ParameterChange;
import poc.scenario.impl.PasswordPolicy;
import poc.scenario.impl.PointInTimeRecovery;
import poc.scenario.impl.PrimaryKillFailover;
import poc.scenario.impl.PrimarySelection;
import poc.scenario.impl.ReadYourWrites;
import poc.scenario.impl.StandbySourceSwitch;
import poc.scenario.impl.SyncCandidateLoss;
import poc.scenario.impl.TakeoverWithoutFencing;
import poc.scenario.impl.VersionLockIntegrity;
import poc.scenario.impl.TlsEnforcement;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Static registry of implemented scenarios. Descriptions, requirement links and environments live
 * in the scenario catalog; this table only binds an id to its implementation and to the suites it
 * belongs to.
 */
public final class ScenarioRegistry {

    public record Entry(String id, List<String> suites, Supplier<Scenario> factory) {
    }

    private static final Map<String, Entry> ENTRIES = new LinkedHashMap<>();

    static {
        register("VER-01", List.of("gate0"), VersionLockIntegrity::new);
        register("VER-04", List.of("gate0"), LicenseGateEvidence::new);
        register("VER-07", List.of("gate0"), EnvironmentBaseline::new);
        register("HA-03", List.of("local-ha"), PrimaryKillFailover::new);
        register("REC-01", List.of("recovery"), BackupRestoreCheck::new);
        register("SEC-01", List.of("security"), TlsEnforcement::new);
        register("OBS-01", List.of("ops"), MonitoringCoverage::new);
        register("HA-05", List.of("local-ha"), SyncCandidateLoss::new);
        register("HA-06", List.of("local-ha"), AllStandbysLost::new);
        register("HA-09", List.of("local-ha"), FormerPrimaryRejoin::new);
        register("NET-01", List.of("local-ha"), DcsIsolationFencing::new);
        register("NET-04", List.of("local-ha"), () -> new DcsQuorumLoss(false));
        register("NET-05", List.of("local-ha"), () -> new DcsQuorumLoss(true));
        register("CLI-01", List.of("local-ha"), PrimarySelection::new);
        register("CLI-06", List.of("local-ha"), ReadYourWrites::new);
        register("RES-04", List.of("local-ha"), ConnectionBudget::new);
        register("RES-05", List.of("local-ha", "recovery"), ArchiveOutage::new);
        register("ALR-01", List.of("ops"), AlertFiring::new);
        register("DR-02", List.of("dr"), StandbySourceSwitch::new);
        register("DR-03", List.of("dr"), TakeoverWithoutFencing::new);
        register("INT-01", List.of("recovery"), IntegrityChecks::new);
        register("REC-03", List.of("recovery"), PointInTimeRecovery::new);
        register("PWD-01", List.of("security"), PasswordPolicy::new);
        register("AUD-01", List.of("security"), AuditCoverage::new);
        register("OPS-03", List.of("ops"), ParameterChange::new);
        poc.scenario.functional.FunctionalScenarios.entries().forEach(e -> ENTRIES.put(e.id(), e));
    }

    private ScenarioRegistry() {
    }

    private static void register(String id, List<String> suites, Supplier<Scenario> factory) {
        ENTRIES.put(id, new Entry(id, suites, factory));
    }

    public static Map<String, Entry> all() {
        return ENTRIES;
    }

    public static Entry get(String id) {
        Entry e = ENTRIES.get(id);
        if (e == null) {
            throw new IllegalArgumentException("no implementation registered for scenario " + id);
        }
        return e;
    }

    public static List<String> suite(String suite) {
        return ENTRIES.values().stream().filter(e -> e.suites().contains(suite)).map(Entry::id).toList();
    }
}
