package poc.fault;

import com.fasterxml.jackson.databind.JsonNode;
import poc.infra.Docker;
import poc.infra.Json;
import poc.infra.Proc;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Fault injection through the Docker engine. The undo journal is an append-only JSON-lines file:
 * an "inject" record is written (and forced) before the fault, an "undone" record after its undo.
 */
public final class DockerFaultInjector implements FaultInjector {

    private final Function<String, Docker> dockerForNode;
    private final Path journal;

    public DockerFaultInjector(Function<String, Docker> dockerForNode, Path journal) {
        this.dockerForNode = dockerForNode;
        this.journal = journal;
    }

    @Override
    public void kill(String node) {
        inject("kill", node, null, List.of("start", node));
        docker(node).run("kill", "--signal", "KILL", node).check();
    }

    @Override
    public void stop(String node) {
        inject("stop", node, null, List.of("start", node));
        docker(node).run(java.time.Duration.ofMinutes(2), List.of("stop", node)).check();
    }

    @Override
    public void start(String node) {
        docker(node).run("start", node).check();
        markUndone(r -> r.path("node").asText().equals(node)
                && Set.of("kill", "stop").contains(r.path("action").asText()));
    }

    @Override
    public void pause(String node) {
        inject("pause", node, null, List.of("unpause", node));
        docker(node).run("pause", node).check();
    }

    @Override
    public void unpause(String node) {
        docker(node).run("unpause", node).check();
        markUndone(r -> r.path("node").asText().equals(node) && "pause".equals(r.path("action").asText()));
    }

    @Override
    public void disconnect(String node, String network) {
        inject("disconnect", node, network, List.of("network", "connect", network, node));
        docker(node).run("network", "disconnect", network, node).check();
    }

    @Override
    public void reconnect(String node, String network) {
        docker(node).run("network", "connect", network, node).check();
        markUndone(r -> r.path("node").asText().equals(node) && "disconnect".equals(r.path("action").asText())
                && network.equals(r.path("network").asText()));
    }

    @Override
    public void isolate(String node, List<String> peers) {
        List<String> ips = new ArrayList<>();
        for (String p : peers) {
            Docker d = docker(p);
            if (!d.exists("container", p)) {
                continue;
            }
            d.inspect(p).path("NetworkSettings").path("Networks").forEach(n -> {
                String ip = n.path("IPAddress").asText();
                if (!ip.isBlank()) {
                    ips.add(ip);
                }
            });
        }
        StringBuilder rules = new StringBuilder();
        ips.forEach(ip -> rules.append("iptables -A OUTPUT -d ").append(ip).append(" -j DROP && "));
        rules.append("iptables -S OUTPUT");
        inject("isolate", node, null, netns(node, "iptables -F OUTPUT"));
        docker(node).run(java.time.Duration.ofMinutes(1), netns(node, rules.toString())).check();
    }

    @Override
    public void heal(String node) {
        docker(node).run(java.time.Duration.ofMinutes(1), netns(node, "iptables -F OUTPUT")).check();
        markUndone(r -> r.path("node").asText().equals(node) && "isolate".equals(r.path("action").asText()));
    }

    /** A short-lived helper that joins the node's network namespace with packet-filter rights. */
    private static List<String> netns(String node, String script) {
        return List.of("run", "--rm", "--network", "container:" + node, "--cap-add", "NET_ADMIN", TOOLS_IMAGE, "sh", "-c", script);
    }

    private static final String TOOLS_IMAGE = "pgpoc/tools:poc";

    @Override
    public List<String> recover() {
        List<String> done = new ArrayList<>();
        for (JsonNode r : openFaults()) {
            List<String> undo = new ArrayList<>();
            r.path("undo").forEach(a -> undo.add(a.asText()));
            String node = r.path("node").asText();
            Proc.Result res = docker(node).run(java.time.Duration.ofMinutes(2), undo);
            String already = res.err().toLowerCase();
            boolean ok = res.ok() || already.contains("already") || already.contains("not paused")
                    || already.contains("is not running") && undo.getFirst().equals("unpause");
            done.add(String.join(" ", undo) + " -> " + (ok ? "ok" : "failed: " + res.err().strip()));
            if (ok) {
                record(Map.of("event", "undone", "id", r.path("id").asText()));
            }
        }
        return done;
    }

    // ---------------------------------------------------------------- journal

    private void inject(String action, String node, String network, List<String> undo) {
        Map<String, Object> rec = new LinkedHashMap<>();
        rec.put("event", "inject");
        rec.put("id", UUID.randomUUID().toString());
        rec.put("action", action);
        rec.put("node", node);
        if (network != null) {
            rec.put("network", network);
        }
        rec.put("undo", undo);
        record(rec);
    }

    private void markUndone(java.util.function.Predicate<JsonNode> match) {
        for (JsonNode r : openFaults()) {
            if (match.test(r)) {
                record(Map.of("event", "undone", "id", r.path("id").asText()));
            }
        }
    }

    /** Injected faults without a matching "undone" record, oldest first. */
    public List<JsonNode> openFaults() {
        if (!Files.exists(journal)) {
            return List.of();
        }
        try {
            List<JsonNode> injected = new ArrayList<>();
            Set<String> undone = new HashSet<>();
            for (String l : Files.readAllLines(journal)) {
                if (l.isBlank()) {
                    continue;
                }
                JsonNode n = Json.parse(l);
                if ("inject".equals(n.path("event").asText())) {
                    injected.add(n);
                } else {
                    undone.add(n.path("id").asText());
                }
            }
            return injected.stream().filter(n -> !undone.contains(n.path("id").asText())).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private synchronized void record(Map<String, Object> rec) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("ts", Instant.now().toString());
        line.putAll(rec);
        try {
            Files.createDirectories(journal.getParent());
            Files.writeString(journal, Json.compact(line) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND,
                    StandardOpenOption.SYNC);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Docker docker(String node) {
        return dockerForNode.apply(node);
    }
}
