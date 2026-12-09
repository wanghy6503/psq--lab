package poc.scenario.impl;

import poc.db.Db;
import poc.infra.Http;
import poc.infra.Patroni;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every member takes a turn as primary through planned switchovers. After each switchover a new
 * connection from the one multi-host URL (verify-full TLS, targetServerType=primary) must land on
 * the new primary, and a secondary-targeted connection must land elsewhere.
 */
public final class PrimarySelection implements Scenario {

    private String site;
    private final Checks checks = new Checks();
    private final List<Map<String, Object>> rounds = new ArrayList<>();

    @Override
    public void prepare(ScenarioContext ctx) {
        site = ctx.primarySite();
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(2));
    }

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        Patroni p = ctx.cluster().patroni(site);
        List<String> hosts = ctx.inventory().names(site, "pg");
        for (String target : hosts) {
            Map<String, Object> round = new LinkedHashMap<>();
            round.put("target", target);
            String leader = p.leaderName();
            if (!target.equals(leader)) {
                Instant t0 = Instant.now();
                Http.Response r = p.switchover(leader, target);
                round.put("switchover_http", r.status() + " " + r.body().strip());
                ctx.cluster().waitFor("leader " + target, Duration.ofMinutes(2),
                        () -> target.equals(p.leaderName()) && p.leader().map(Patroni.Member::isRunning).orElse(false));
                ctx.cluster().waitHealthy(site, Duration.ofMinutes(3));
                round.put("switchover_s", Duration.between(t0, Instant.now()).toMillis() / 1000.0);
            }
            Instant c0 = Instant.now();
            String primaryHost = serverHost(ctx, hosts, "primary");
            round.put("connect_ms", Duration.between(c0, Instant.now()).toMillis());
            String secondaryHost = serverHost(ctx, hosts, "secondary");
            round.put("primary_connection_on", primaryHost);
            round.put("secondary_connection_on", secondaryHost);
            checks.expect(target.equals(primaryHost), "with " + target + " as leader the primary-targeted connection lands on " + primaryHost)
                    .expect(secondaryHost != null && !target.equals(secondaryHost),
                            "with " + target + " as leader the secondary-targeted connection lands on a standby (" + secondaryHost + ")");
            rounds.add(round);
        }
        ctx.evidenceJson("rounds.json", rounds);
    }

    /** Resolves which member answered by asking the server for its own Patroni member name. */
    private static String serverHost(ScenarioContext ctx, List<String> hosts, String target) throws Exception {
        try (Connection c = Db.connect(hosts, "postgres", "postgres", target); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("select pg_is_in_recovery(), inet_server_addr()::text")) {
            rs.next();
            String addr = rs.getString(2).replaceAll("/.*", "");
            for (String h : hosts) {
                var nets = ctx.cluster().docker(ctx.inventory().node(h)).inspect(h).path("NetworkSettings").path("Networks");
                for (var n : nets) {
                    if (addr.equals(n.path("IPAddress").asText())) {
                        return h;
                    }
                }
            }
            return "unknown address " + addr;
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
