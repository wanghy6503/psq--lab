package poc.scenario.impl;

import com.fasterxml.jackson.databind.JsonNode;
import poc.infra.Cluster;
import poc.infra.Http;
import poc.infra.Json;
import poc.infra.Patroni;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Alert rules fire on a real fault, not only in their unit tests: a standby is stopped, and the
 * node-down alerts for its Patroni API and its database must become firing in Prometheus and reach
 * Alertmanager; once the standby is back they must resolve.
 */
public final class AlertFiring implements Scenario {

    /** Rule hold time (2 min) plus scrape and evaluation intervals plus slack. */
    static final Duration FIRE_WITHIN = Duration.ofMinutes(4);
    static final Duration RESOLVE_WITHIN = Duration.ofMinutes(4);
    static final List<String> EXPECTED = List.of("TargetDown", "PostgresProbeFailed");

    private String site;
    private String standby;
    private final Checks checks = new Checks();

    @Override
    public void prepare(ScenarioContext ctx) {
        site = ctx.primarySite();
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(2));
        standby = ctx.cluster().patroni(site).members().stream().filter(m -> !m.isLeader()).map(Patroni.Member::name).findFirst().orElseThrow();
    }

    @Override
    public void execute(ScenarioContext ctx) {
        Http http = new Http(null);
        Instant stop = Instant.now();
        ctx.log("stopping standby " + standby);
        ctx.faults().stop(standby);
        for (String alert : EXPECTED) {
            Instant fired = waitAlert(http, alert, true, stop.plus(FIRE_WITHIN));
            ctx.metric(alert + "_firing_after_s", fired == null ? null : Duration.between(stop, fired).toSeconds());
            checks.expect(fired != null, alert + " firing for " + standby + " within " + FIRE_WITHIN.toMinutes() + " min");
        }
        Http.Response am = http.get("http://alertmanager:9093/api/v2/alerts?active=true");
        ctx.evidence("alertmanager-active.json", am.body());
        checks.expect(am.ok() && am.body().contains(standby), "Alertmanager received the alerts for " + standby);

        Instant start = Instant.now();
        ctx.log("restarting " + standby);
        ctx.faults().start(standby);
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(3));
        for (String alert : EXPECTED) {
            Instant resolved = waitAlert(http, alert, false, start.plus(RESOLVE_WITHIN));
            ctx.metric(alert + "_resolved_after_s", resolved == null ? null : Duration.between(start, resolved).toSeconds());
            checks.expect(resolved != null, alert + " resolved after " + standby + " returned");
        }
        ctx.evidence("prometheus-alerts-after.json", http.get(MonitoringCoverage.PROM + "/api/v1/alerts").body());
    }

    /** Waits until the alert for the standby is firing (or no longer pending/firing); returns when. */
    private Instant waitAlert(Http http, String alert, boolean firing, Instant deadline) {
        while (Instant.now().isBefore(deadline)) {
            Http.Response r = http.get(MonitoringCoverage.PROM + "/api/v1/alerts");
            if (r.ok()) {
                boolean active = false;
                for (JsonNode a : Json.parse(r.body()).path("data").path("alerts")) {
                    if (alert.equals(a.path("labels").path("alertname").asText())
                            && a.path("labels").path("instance").asText().startsWith(standby)
                            && (!firing || "firing".equals(a.path("state").asText()))) {
                        active = true;
                    }
                }
                if (active == firing) {
                    return Instant.now();
                }
            }
            Cluster.sleep(Duration.ofSeconds(5));
        }
        return null;
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }

    @Override
    public void cleanup(ScenarioContext ctx) {
        if (standby != null && !"running".equals(ctx.cluster().docker(ctx.inventory().node(standby)).state(standby))) {
            ctx.faults().start(standby);
            ctx.cluster().waitHealthy(site, Duration.ofMinutes(3));
        }
    }
}
