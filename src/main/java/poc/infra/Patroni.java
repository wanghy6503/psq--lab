package poc.infra;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Patroni REST API of one cluster, reached over TLS on the management network. */
public final class Patroni {

    public record Member(String name, String role, String state, String host, int timeline, long lagBytes,
                         boolean pendingRestart) {
        public boolean isLeader() {
            return "leader".equals(role) || "standby_leader".equals(role);
        }

        public boolean isRunning() {
            return "running".equals(state) || "streaming".equals(state);
        }
    }

    private final Http http;
    private final List<String> nodes;

    public Patroni(Http http, List<String> nodes) {
        this.http = http;
        this.nodes = nodes;
    }

    private static String base(String node) {
        return "https://" + node + ":8008";
    }

    /** Cluster view from the first member that answers. */
    public Optional<JsonNode> cluster() {
        for (String n : nodes) {
            Http.Response r = http.get(base(n) + "/cluster");
            if (r.ok()) {
                return Optional.of(Json.parse(r.body()));
            }
        }
        return Optional.empty();
    }

    public List<Member> members() {
        List<Member> out = new ArrayList<>();
        cluster().ifPresent(c -> c.path("members").forEach(m -> out.add(new Member(
                m.path("name").asText(), m.path("role").asText(), m.path("state").asText(),
                m.path("host").asText(), m.path("timeline").asInt(-1),
                m.path("lag").isNumber() ? m.path("lag").asLong() : -1,
                m.path("pending_restart").asBoolean(false)))));
        return out;
    }

    public Optional<Member> leader() {
        return members().stream().filter(Member::isLeader).findFirst();
    }

    /** Leader name, or null; tolerant of members that do not answer. */
    public String leaderName() {
        return leader().map(Member::name).orElse(null);
    }

    public JsonNode config() {
        for (String n : nodes) {
            Http.Response r = http.get(base(n) + "/config");
            if (r.ok()) {
                return Json.parse(r.body());
            }
        }
        throw new IllegalStateException("no Patroni member answered /config");
    }

    public Http.Response patchConfig(String json) {
        Http.Response last = null;
        for (String n : nodes) {
            last = http.send("PATCH", base(n) + "/config", json, "patroni", Pki.secret("patroni-rest"));
            if (last.ok()) {
                return last;
            }
        }
        return last;
    }

    public Http.Response restart(String node, boolean onlyPending) {
        return http.send("POST", base(node) + "/restart", onlyPending ? "{\"restart_pending\": true}" : "{}",
                "patroni", Pki.secret("patroni-rest"));
    }

    public Http.Response switchover(String leader, String candidate) {
        String body = "{\"leader\":\"" + leader + "\"" + (candidate == null ? "" : ",\"candidate\":\"" + candidate + "\"") + "}";
        return http.send("POST", base(leader) + "/switchover", body, "patroni", Pki.secret("patroni-rest"));
    }

    public Http.Response memberStatus(String node) {
        return http.get(base(node) + "/patroni");
    }

    public String metrics(String node) {
        Http.Response r = http.get(base(node) + "/metrics");
        return r.ok() ? r.body() : "";
    }
}
