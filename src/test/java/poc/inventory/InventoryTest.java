package poc.inventory;

import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class InventoryTest {

    private static Path project(String rel) {
        return Path.of(System.getProperty("poc.home", ".")).resolve(rel);
    }

    @Test
    public void localMinDescribesTwoSitesWithQuorumCapableSizes() {
        Inventory inv = Inventory.load(project("inventory/local-min.yaml"));
        assertThat(inv.primarySite()).isEqualTo("a");
        assertThat(inv.names("a", "pg")).containsExactly("pg-a1", "pg-a2", "pg-a3");
        assertThat(inv.names("a", "etcd")).hasSize(3);
        // The standby site needs two nodes so strict synchronous replication still works after a takeover.
        assertThat(inv.names("b", "pg")).hasSize(2);
        assertThat(inv.repoHost("a")).isEqualTo("repo-a");
        assertThat(inv.networks()).containsValues("pgpoc-site-a", "pgpoc-site-b", "pgpoc-wan", "pgpoc-mgmt", "pgpoc-client");
        assertThat(inv.evidenceGrade()).isEqualTo("LAB");
    }

    @Test
    public void rejectsNodesOnUnknownSites() throws Exception {
        Path f = Files.createTempFile("inv", ".yaml");
        Files.writeString(f, """
                name: broken
                evidence_grade: LAB
                prefix: x
                stanza: s
                track: pg18
                min_free_memory_mb: 1
                sites:
                  a: { role: primary, scope: s-a }
                kinds:
                  pg: { memory_mb: 1, cpus: 1 }
                  etcd: { memory_mb: 1, cpus: 1 }
                nodes:
                  - { name: pg-a1, kind: pg, site: a }
                  - { name: etcd-a1, kind: etcd, site: a }
                  - { name: pg-z1, kind: pg, site: z }
                monitoring: { enabled: false }
                """);
        assertThatThrownBy(() -> Inventory.load(f)).hasMessageContaining("unknown site z");
    }
}
