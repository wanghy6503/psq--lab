package poc.infra;

import poc.inventory.Inventory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/**
 * Certificates and generated credentials. Both live in named volumes and are produced by the tools
 * image, so private keys are created on the engine host and never pass through the workstation.
 * Every consumer mounts only its own sub-directory; the harness mounts the CA and its own copies.
 */
public final class Pki {

    /** Every generated credential. Database role credentials are named after the role. */
    public static final List<String> SECRETS = List.of(
            "postgres", "replicator", "rewinder", "patroni-rest", "etcd-root", "etcd-patroni",
            "cipher-pass", "ecif_app", "ecif_ro", "ecif_loader", "ecif_monitor");

    private static final String UID_POSTGRES = "999 999";
    private static final String UID_ROOT = "0 0";
    private static final String UID_NOBODY = "65534 65534";

    private final Inventory inv;
    private final Docker docker;

    public Pki(Inventory inv, Docker docker) {
        this.inv = inv;
        this.docker = docker;
    }

    public String pkiVolume() {
        return inv.volume("pki");
    }

    public String secretsVolume() {
        return inv.volume("secrets");
    }

    /** Issues missing certificates and credentials; existing ones are kept. */
    public String issue() {
        docker.ensureVolume(pkiVolume());
        docker.ensureVolume(secretsVolume());
        StringBuilder certs = new StringBuilder();
        for (Inventory.Node n : inv.nodes()) {
            String owner = "etcd".equals(n.kind()) ? UID_ROOT : UID_POSTGRES;
            certs.append(n.name()).append(' ').append(owner).append(' ').append(n.name())
                    .append("pg".equals(n.kind()) ? " etcd-client" : "").append('\n');
        }
        for (String site : inv.sites().keySet()) {
            certs.append("restore-").append(site).append(' ').append(UID_POSTGRES).append(" restore-").append(site).append('\n');
        }
        certs.append("prometheus ").append(UID_NOBODY).append(" prometheus\n");
        certs.append("pg-exporter ").append(UID_NOBODY).append(" pg-exporter\n");
        certs.append("harness ").append(UID_ROOT).append(" harness\n");

        String secrets = "pg " + UID_POSTGRES + " postgres replicator rewinder patroni-rest etcd-patroni\n"
                + "repo " + UID_POSTGRES + " cipher-pass\n"
                + "pgbouncer " + UID_POSTGRES + " ecif_app ecif_monitor\n"
                + "harness " + UID_ROOT + " " + String.join(" ", SECRETS) + "\n";

        String out1 = tools(certs.toString(), "issue-certs.sh");
        String out2 = tools(secrets, "gen-secrets.sh");
        return (out1 + out2).strip();
    }

    private String tools(String stdin, String script) {
        return docker.runInput(stdin.getBytes(StandardCharsets.UTF_8), Duration.ofMinutes(2), List.of(
                "run", "--rm", "-i", "-v", pkiVolume() + ":/pki", "-v", secretsVolume() + ":/secrets",
                Images.TOOLS, script)).check().out();
    }

    /** Reads a credential from the harness copy of the secrets volume. */
    public static String secret(String name) {
        try {
            return Files.readString(Path.of("/secrets/harness", name)).strip();
        } catch (IOException e) {
            throw new UncheckedIOException("credential " + name + " is not available; run `poc certs issue` first", e);
        }
    }

    /** CA certificate path as seen by the harness. */
    public static Path caFile() {
        return Path.of("/pki/harness/ca.crt");
    }
}
