package poc.infra;

import com.fasterxml.jackson.databind.JsonNode;
import poc.inventory.Inventory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Controlled cross-site takeover. Promotion of the standby site is allowed only with fencing
 * evidence for the site it replicates from: a record, made by the fencing step itself, that every
 * node of that site was stopped, re-confirmed against the engine at takeover time. Not being able to
 * reach the old site is never accepted as evidence, because a network partition looks the same.
 * After promotion the site opens for writes only when a synchronous canary commit is confirmed by a
 * local standby.
 */
public final class DisasterRecovery {

    /** Fencing evidence older than this is considered stale. */
    public static final Duration EVIDENCE_MAX_AGE = Duration.ofMinutes(30);

    public static final class TakeoverRefused extends RuntimeException {
        public TakeoverRefused(String message) {
            super(message);
        }
    }

    private final Cluster cluster;
    private final Home home;
    private final Consumer<String> log;

    public DisasterRecovery(Cluster cluster, Home home, Consumer<String> log) {
        this.cluster = cluster;
        this.home = home;
        this.log = log;
    }

    /**
     * Stops every node of a site and writes the fencing evidence. On container hosts this is an
     * administrative stop through the engine; on dedicated hosts the same record must come from the
     * power or watchdog mechanism.
     */
    public Path fence(String site) {
        Inventory inv = cluster.inventory();
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("site", site);
        ev.put("method", "container-engine-stop");
        ev.put("evidence_grade", inv.evidenceGrade());
        Map<String, String> states = new LinkedHashMap<>();
        for (Inventory.Node n : inv.nodes(site, null)) {
            Docker d = cluster.docker(n);
            d.run(Duration.ofMinutes(2), List.of("stop", n.name()));
            states.put(n.name(), d.state(n.name()));
        }
        ev.put("node_states", states);
        ev.put("fenced_at", Instant.now().toString());
        ev.put("id", UUID.randomUUID().toString());
        Path f = home.work("dr/fencing-" + site + "-" + Instant.now().toString().replace(':', '-') + ".json");
        Json.writeFile(f, ev);
        log.accept("site " + site + " fenced; evidence " + f);
        return f;
    }

    /** Validates fencing evidence for the site the standby site replicates from; throws when it does not hold. */
    public Map<String, Object> validate(String standbySite, Path evidence) {
        Inventory inv = cluster.inventory();
        String oldSite = inv.sites().get(standbySite).replicateFrom();
        List<String> problems = new ArrayList<>();
        Map<String, Object> out = new LinkedHashMap<>();
        if (evidence == null || !Files.exists(evidence)) {
            throw new TakeoverRefused("no fencing evidence for site " + oldSite + "; unreachability is not evidence");
        }
        JsonNode ev;
        try {
            ev = Json.parse(Files.readString(evidence));
        } catch (java.io.IOException e) {
            throw new TakeoverRefused("fencing evidence unreadable: " + e.getMessage());
        }
        if (!oldSite.equals(ev.path("site").asText())) {
            problems.add("evidence is for site " + ev.path("site").asText() + ", not " + oldSite);
        }
        Instant at = Instant.parse(ev.path("fenced_at").asText("1970-01-01T00:00:00Z"));
        if (Duration.between(at, Instant.now()).compareTo(EVIDENCE_MAX_AGE) > 0) {
            problems.add("evidence older than " + EVIDENCE_MAX_AGE.toMinutes() + " minutes");
        }
        for (Inventory.Node n : inv.nodes(oldSite, null)) {
            String recorded = ev.path("node_states").path(n.name()).asText("missing");
            String now = cluster.docker(n).state(n.name());
            if ("running".equals(recorded) || "missing".equals(recorded)) {
                problems.add(n.name() + " not stopped in the evidence (" + recorded + ")");
            }
            if ("running".equals(now) || "paused".equals(now)) {
                problems.add(n.name() + " is " + now + " again");
            }
        }
        out.put("evidence", evidence.toString());
        out.put("problems", problems);
        if (!problems.isEmpty()) {
            throw new TakeoverRefused("fencing evidence does not hold: " + problems);
        }
        return out;
    }

    /** Promotes the standby site after validating the evidence; returns timings and the canary result. */
    public Map<String, Object> takeover(String standbySite, Path evidence) {
        Map<String, Object> result = new LinkedHashMap<>(validate(standbySite, evidence));
        Instant t0 = Instant.now();
        Patroni p = cluster.patroni(standbySite);
        Http.Response r = p.patchConfig("{\"standby_cluster\": null}");
        if (r == null || !r.ok()) {
            throw new IllegalStateException("cannot remove standby_cluster: " + (r == null ? "no answer" : r.status() + " " + r.body()));
        }
        cluster.waitFor("site " + standbySite + " leader promoted", Duration.ofMinutes(3), () -> cluster.isPromoted(standbySite));
        result.put("promote_s", Duration.between(t0, Instant.now()).toMillis() / 1000.0);
        cluster.waitHealthy(standbySite, Duration.ofMinutes(3));
        result.put("sync_ready_s", Duration.between(t0, Instant.now()).toMillis() / 1000.0);
        result.put("leader", p.leaderName());
        result.put("canary", syncCanary(standbySite));
        log.accept("site " + standbySite + " promoted and open for writes: " + result);
        return result;
    }

    /** Commits a marker on the new primary and confirms a local synchronous standby holds it. */
    public Map<String, Object> syncCanary(String site) {
        Patroni p = cluster.patroni(site);
        String leader = p.leaderName();
        Docker d = cluster.docker(cluster.inventory().node(leader));
        String id = UUID.randomUUID().toString();
        d.psql(leader, "postgres", "create schema if not exists poc_dr; create table if not exists poc_dr.canary(id uuid primary key, at timestamptz default now());"
                + "insert into poc_dr.canary(id) values ('" + id + "')").check();
        String ssn = d.psql(leader, "postgres", "show synchronous_standby_names").outTrim();
        String standby = p.members().stream().filter(m -> !m.isLeader()).map(Patroni.Member::name).findFirst().orElse(null);
        boolean onStandby = false;
        if (standby != null) {
            Docker sd = cluster.docker(cluster.inventory().node(standby));
            Instant deadline = Instant.now().plusSeconds(15);
            while (!onStandby && Instant.now().isBefore(deadline)) {
                onStandby = "1".equals(sd.psql(standby, "postgres", "select count(*) from poc_dr.canary where id = '" + id + "'").outTrim());
                Cluster.sleep(Duration.ofMillis(300));
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("canary_id", id);
        m.put("synchronous_standby_names", ssn);
        m.put("standby", standby);
        m.put("confirmed_on_standby", onStandby);
        if (ssn.isBlank() || !onStandby) {
            throw new IllegalStateException("synchronous canary failed on site " + site + ": " + m);
        }
        return m;
    }
}
