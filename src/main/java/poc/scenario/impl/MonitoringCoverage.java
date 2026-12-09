package poc.scenario.impl;

import com.fasterxml.jackson.databind.JsonNode;
import poc.infra.Docker;
import poc.infra.Http;
import poc.infra.Json;
import poc.infra.Proc;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The monitoring plane sees every deployed component: all scrape targets are up, the metrics the
 * alert rules depend on are present, the rule unit tests pass against the deployed rule files, and
 * Alertmanager is ready. Alerts firing in the steady state are recorded as evidence.
 */
public final class MonitoringCoverage implements Scenario {

    static final String PROM = "http://prometheus:9090";
    /** One metric per source that the alert rules depend on. */
    static final List<String> REQUIRED_SERIES = List.of(
            "patroni_primary", "patroni_postgres_timeline", "patroni_dcs_last_seen",
            "pg_up", "pg_stat_archiver_failed_count",
            "etcd_server_has_leader",
            "pgbackrest_exporter_status");

    private final Checks checks = new Checks();

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        Http http = new Http(null);
        Docker docker = Docker.local();

        // Targets: wait for one scrape cycle after (re)start, then require every target up.
        List<String> down = new ArrayList<>();
        int[] total = {0};
        Instant deadline = Instant.now().plus(Duration.ofSeconds(120));
        do {
            down.clear();
            Http.Response r = http.get(PROM + "/api/v1/targets?state=active");
            if (r.ok()) {
                JsonNode active = Json.parse(r.body()).path("data").path("activeTargets");
                total[0] = active.size();
                active.forEach(t -> {
                    if (!"up".equals(t.path("health").asText())) {
                        down.add(t.path("labels").path("job").asText() + "/" + t.path("labels").path("instance").asText()
                                + ": " + t.path("lastError").asText());
                    }
                });
                ctx.evidence("targets.json", r.body());
            }
            if (total[0] > 0 && down.isEmpty()) {
                break;
            }
            Thread.sleep(5_000);
        } while (Instant.now().isBefore(deadline));
        ctx.metric("targets_total", total[0]);
        ctx.metric("targets_down", down);
        checks.expect(total[0] > 0 && down.isEmpty(), "all " + total[0] + " scrape targets up" + (down.isEmpty() ? "" : " (down: " + down + ")"));

        Map<String, Integer> series = new LinkedHashMap<>();
        for (String m : REQUIRED_SERIES) {
            Http.Response r = http.get(PROM + "/api/v1/query?query=" + URLEncoder.encode(m, StandardCharsets.UTF_8));
            int n = r.ok() ? Json.parse(r.body()).path("data").path("result").size() : -1;
            series.put(m, n);
            checks.expect(n > 0, "series " + m + " present (" + n + ")");
        }
        ctx.metric("required_series", series);

        // Rule unit tests against exactly the files Prometheus loaded from the configuration volume.
        String volume = ctx.inventory().volume("monitoring-config");
        String image = docker.inspect("prometheus").path("Config").path("Image").asText();
        Proc.Result test = docker.run(Duration.ofMinutes(2), List.of("run", "--rm", "-v", volume + ":/cfg:ro",
                "--entrypoint", "sh", image, "-c", "cd /cfg/rules-tests && promtool test rules *.yml && promtool check rules /cfg/rules/*.yml"));
        ctx.evidence("promtool.txt", test.out() + test.err());
        checks.expect(test.ok(), "promtool rule unit tests and rule checks pass on the deployed files");

        Http.Response am = http.get("http://alertmanager:9093/-/ready");
        checks.expect(am.ok(), "Alertmanager ready");
        Http.Response alerts = http.get(PROM + "/api/v1/alerts");
        if (alerts.ok()) {
            ctx.evidence("alerts-steady-state.json", alerts.body());
            List<String> firing = new ArrayList<>();
            Json.parse(alerts.body()).path("data").path("alerts").forEach(a -> {
                if ("firing".equals(a.path("state").asText())) {
                    firing.add(a.path("labels").path("alertname").asText() + "@" + a.path("labels").path("instance").asText());
                }
            });
            ctx.metric("alerts_firing_steady_state", firing);
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
