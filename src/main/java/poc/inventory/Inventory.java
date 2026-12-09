package poc.inventory;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import poc.infra.Json;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deployment description: which nodes exist, on which site, with which resources. The same images
 * and compose files are used for every inventory; only this description changes between a laptop
 * engine and dedicated hosts.
 */
@JsonIgnoreProperties(ignoreUnknown = false)
public record Inventory(
        String name,
        @JsonProperty("evidence_grade") String evidenceGrade,
        String prefix,
        String stanza,
        String track,
        @JsonProperty("min_free_memory_mb") int minFreeMemoryMb,
        Map<String, Site> sites,
        Map<String, Resources> kinds,
        List<Node> nodes,
        Monitoring monitoring) {

    public record Site(String role, String scope, @JsonProperty("replicate_from") String replicateFrom) {
        public boolean isPrimary() {
            return "primary".equals(role);
        }
    }

    public record Resources(@JsonProperty("memory_mb") int memoryMb, double cpus) {
    }

    /** A node; {@code context} names the Docker context of the host that runs it (null = default). */
    public record Node(String name, String kind, String site, String context) {
    }

    public record Monitoring(boolean enabled) {
    }

    public static Inventory load(Path file) {
        try {
            Inventory inv = Json.YAML.readValue(file.toFile(), Inventory.class);
            inv.validate();
            return inv;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read inventory " + file, e);
        }
    }

    void validate() {
        List<String> problems = new ArrayList<>();
        if (prefix == null || !prefix.matches("[a-z][a-z0-9-]*")) {
            problems.add("prefix must be lower-case alphanumeric");
        }
        if (!"LAB".equals(evidenceGrade) && !"HOST".equals(evidenceGrade)) {
            problems.add("evidence_grade must be LAB or HOST");
        }
        for (Node n : nodes) {
            if (!sites.containsKey(n.site())) {
                problems.add(n.name() + ": unknown site " + n.site());
            }
            if (!kinds.containsKey(n.kind())) {
                problems.add(n.name() + ": unknown kind " + n.kind());
            }
        }
        sites.forEach((id, s) -> {
            if (nodes(id, "pg").isEmpty()) {
                problems.add("site " + id + " has no pg nodes");
            }
            if (nodes(id, "etcd").isEmpty()) {
                problems.add("site " + id + " has no etcd members");
            }
        });
        if (sites.values().stream().filter(Site::isPrimary).count() != 1) {
            problems.add("exactly one site must have role primary");
        }
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException("invalid inventory " + name + ": " + problems);
        }
    }

    public List<Node> nodes(String site, String kind) {
        return nodes.stream()
                .filter(n -> site == null || n.site().equals(site))
                .filter(n -> kind == null || n.kind().equals(kind))
                .toList();
    }

    public List<String> names(String site, String kind) {
        return nodes(site, kind).stream().map(Node::name).toList();
    }

    public Node node(String name) {
        return nodes.stream().filter(n -> n.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no node " + name + " in inventory " + this.name));
    }

    public String primarySite() {
        return sites.entrySet().stream().filter(e -> e.getValue().isPrimary()).findFirst().orElseThrow().getKey();
    }

    public Resources resources(String kind) {
        return kinds.get(kind);
    }

    public String repoHost(String site) {
        List<String> repos = names(site, "repo");
        return repos.isEmpty() ? null : repos.getFirst();
    }

    public String network(String role) {
        return prefix + "-" + role;
    }

    public String siteNetwork(String site) {
        return prefix + "-site-" + site;
    }

    /** Every network the deployment uses, in creation order. */
    public Map<String, String> networks() {
        Map<String, String> m = new LinkedHashMap<>();
        sites.keySet().forEach(s -> m.put("site-" + s, siteNetwork(s)));
        m.put("wan", network("wan"));
        m.put("mgmt", network("mgmt"));
        m.put("client", network("client"));
        return m;
    }

    public String volume(String suffix) {
        return prefix + "-" + suffix;
    }
}
