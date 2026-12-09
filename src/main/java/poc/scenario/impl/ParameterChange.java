package poc.scenario.impl;

import com.fasterxml.jackson.databind.JsonNode;
import poc.infra.Cluster;
import poc.infra.Http;
import poc.infra.Patroni;
import poc.ledger.Reconciliation;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.time.Duration;
import java.util.List;

/**
 * Parameters change only through the DCS. A reloadable parameter takes effect on every member
 * without a restart; a restart-only parameter stays at its old value and is flagged pending until a
 * rolling restart (standbys first, leader last) applies it. Both are then put back. Writes continue
 * throughout and no acknowledged write may be lost.
 */
public final class ParameterChange implements Scenario {

    static final String RELOADABLE = "log_min_duration_statement";
    static final String RESTART_ONLY = "shared_buffers";

    private String site;
    private String reloadBefore;
    private String restartBefore;
    private final Checks checks = new Checks();

    @Override
    public void prepare(ScenarioContext ctx) {
        site = ctx.primarySite();
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(2));
        JsonNode params = ctx.cluster().patroni(site).config().path("postgresql").path("parameters");
        reloadBefore = params.path(RELOADABLE).asText();
        restartBefore = params.path(RESTART_ONLY).asText();
        ctx.metric("baseline", RELOADABLE + "=" + reloadBefore + ", " + RESTART_ONLY + "=" + restartBefore);
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        Patroni p = ctx.cluster().patroni(site);
        List<String> nodes = ctx.inventory().names(site, "pg");
        try (WriteLoad load = new WriteLoad(ctx, "ops03", 10)) {
            patch(p, RELOADABLE, "750");
            ctx.cluster().waitFor(RELOADABLE + " effective everywhere", Duration.ofSeconds(60),
                    () -> nodes.stream().allMatch(n -> "750ms".equals(show(ctx, n, RELOADABLE))));
            checks.expect(p.members().stream().noneMatch(Patroni.Member::pendingRestart),
                    "a reloadable change takes effect on every member without a pending restart");

            patch(p, RESTART_ONLY, "160MB");
            ctx.cluster().waitFor("pending restart flagged", Duration.ofSeconds(60),
                    () -> p.members().stream().allMatch(Patroni.Member::pendingRestart));
            String stillOld = show(ctx, p.leaderName(), RESTART_ONLY);
            checks.expect(!"160MB".equals(stillOld), "a restart-only change is not in effect before the restart (" + stillOld + ")");
            rollingRestart(ctx, p);
            checks.expect(nodes.stream().allMatch(n -> "160MB".equals(show(ctx, n, RESTART_ONLY))),
                    "after the rolling restart every member runs with the new value")
                    .expect(p.members().stream().noneMatch(Patroni.Member::pendingRestart), "no member left pending a restart");

            patch(p, RELOADABLE, reloadBefore);
            patch(p, RESTART_ONLY, restartBefore);
            ctx.cluster().waitFor("pending restart flagged for the revert", Duration.ofSeconds(60),
                    () -> p.members().stream().allMatch(Patroni.Member::pendingRestart));
            rollingRestart(ctx, p);
            JsonNode dcs = p.config().path("postgresql").path("parameters");
            checks.expect(restartBefore.equals(dcs.path(RESTART_ONLY).asText()) && reloadBefore.equals(dcs.path(RELOADABLE).asText()),
                    "DCS holds the baseline again")
                    .expect(nodes.stream().allMatch(n -> restartBefore.equals(show(ctx, n, RESTART_ONLY))),
                            "every member runs with the baseline again");
            Reconciliation rec = load.finish();
            checks.safety(rec.lost().isEmpty(), "acknowledged writes lost = " + rec.lost().size())
                    .safety(load.maxWritable() <= 1, "never more than one writable node");
        }
    }

    private void rollingRestart(ScenarioContext ctx, Patroni p) {
        String leader = p.leaderName();
        for (Patroni.Member m : p.members()) {
            if (!m.name().equals(leader)) {
                p.restart(m.name(), true);
                Cluster.sleep(Duration.ofSeconds(3));
                ctx.cluster().waitHealthy(site, Duration.ofMinutes(3));
            }
        }
        p.restart(leader, true);
        Cluster.sleep(Duration.ofSeconds(3));
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(3));
    }

    private static void patch(Patroni p, String name, String value) {
        Http.Response r = p.patchConfig("{\"postgresql\":{\"parameters\":{\"" + name + "\":\"" + value + "\"}}}");
        if (r == null || !r.ok()) {
            throw new IllegalStateException("PATCH " + name + " failed: " + (r == null ? "no answer" : r.body()));
        }
    }

    private static String show(ScenarioContext ctx, String node, String name) {
        return ctx.cluster().docker(ctx.inventory().node(node)).psql(node, "postgres", "show " + name).outTrim();
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
