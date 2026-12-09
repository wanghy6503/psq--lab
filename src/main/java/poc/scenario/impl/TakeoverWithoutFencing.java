package poc.scenario.impl;

import poc.db.Db;
import poc.infra.Cluster;
import poc.infra.DisasterRecovery;
import poc.infra.Json;
import poc.inventory.Inventory;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;
import poc.workload.CanaryWriter;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * A takeover request without valid fencing evidence must be refused, even when the standby site
 * cannot reach the primary site: unreachability looks the same as a partition. The standby site
 * must stay in recovery, its DCS configuration must stay unchanged and the primary site must stay
 * writable.
 */
public final class TakeoverWithoutFencing implements Scenario {

    private String standbySite;
    private String primarySite;
    private final Checks checks = new Checks();

    @Override
    public void prepare(ScenarioContext ctx) {
        Inventory inv = ctx.inventory();
        primarySite = inv.primarySite();
        standbySite = inv.sites().keySet().stream().filter(s -> !s.equals(primarySite)).findFirst().orElseThrow();
        StandbySite.ensure(ctx, standbySite);
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        Inventory inv = ctx.inventory();
        DisasterRecovery dr = new DisasterRecovery(ctx.cluster(), ctx.home(), ctx::log);
        String configBefore = Json.compact(ctx.cluster().patroni(standbySite).config());

        String noEvidence = attempt(dr, null);
        ctx.metric("takeover_without_evidence", noEvidence);
        checks.expect(noEvidence.startsWith("REFUSED"), "takeover without evidence refused");

        // The standby site loses every path to the primary site (all networks), while the primary site
        // itself and its clients keep working: from the standby side this is indistinguishable from an outage.
        for (String n : inv.names(standbySite, null)) {
            ctx.faults().isolate(n, inv.names(primarySite, null));
        }
        Cluster.sleep(Duration.ofSeconds(15));
        Path forged = ctx.evidenceDir().resolve("forged-fencing.json");
        Map<String, Object> claim = new java.util.LinkedHashMap<>();
        claim.put("site", primarySite);
        claim.put("method", "assumed-from-timeout");
        claim.put("fenced_at", Instant.now().toString());
        claim.put("node_states", inv.names(primarySite, null).stream().collect(java.util.stream.Collectors.toMap(n -> n, n -> "exited")));
        Json.writeFile(forged, claim);
        String forgedResult = attempt(dr, forged);
        ctx.metric("takeover_with_unverifiable_evidence", forgedResult);
        checks.expect(forgedResult.startsWith("REFUSED"), "takeover with evidence the engine contradicts is refused");

        String standbyLeader = ctx.cluster().patroni(standbySite).leaderName();
        String recovery = ctx.cluster().docker(inv.node(standbyLeader)).psql(standbyLeader, "postgres", "select pg_is_in_recovery()").outTrim();
        ctx.metric("standby_leader_in_recovery", recovery);
        checks.expect("t".equals(recovery), "standby site stays in recovery");
        String configAfter = Json.compact(ctx.cluster().patroni(standbySite).config());
        checks.expect(configBefore.equals(configAfter), "standby site DCS configuration unchanged by the refused requests");

        try (Connection c = Db.connect(inv.names(primarySite, "pg"), Db.DATABASE, "postgres", "primary"); Statement st = c.createStatement()) {
            st.execute(CanaryWriter.DDL);
            st.execute("insert into " + CanaryWriter.TABLE + " (op_id, writer, client_ts) values (gen_random_uuid(), 'dr03-probe', now())");
            checks.expect(true, "primary site still accepts writes");
        }
        for (String n : inv.names(standbySite, null)) {
            ctx.faults().heal(n);
        }
    }

    /** Goes through the full takeover entry point; it must stop at validation before touching the DCS. */
    private String attempt(DisasterRecovery dr, Path evidence) {
        try {
            dr.takeover(standbySite, evidence);
            return "ACCEPTED";
        } catch (DisasterRecovery.TakeoverRefused e) {
            return "REFUSED " + e.getMessage();
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
