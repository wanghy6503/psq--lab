package poc.infra;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/** etcdctl run inside a member container, authenticated with that member's certificate. */
public final class Etcd {

    private final Docker docker;
    private final List<String> members;

    public Etcd(Docker docker, List<String> members) {
        this.docker = docker;
        this.members = members;
    }

    private Proc.Result ctl(String via, String user, String password, String... args) {
        List<String> env = new ArrayList<>();
        if (user != null) {
            env.add("ETCDCTL_USER=" + user);
            env.add("ETCDCTL_PASSWORD=" + password);
        }
        List<String> cmd = new ArrayList<>(List.of("/usr/local/bin/etcdctl",
                "--endpoints=" + members.stream().map(m -> "https://" + m + ":2379").collect(Collectors.joining(",")),
                "--cacert=/pki/ca.crt", "--cert=/pki/node.crt", "--key=/pki/node.key", "--command-timeout=5s"));
        cmd.addAll(Arrays.asList(args));
        return docker.exec(via, Duration.ofSeconds(30), null, env, cmd.toArray(String[]::new));
    }

    public boolean healthy() {
        for (String m : members) {
            Proc.Result r = ctl(m, null, null, "endpoint", "health", "--cluster");
            if (r.ok()) {
                return true;
            }
        }
        return false;
    }

    /** Raw `endpoint status` table, for evidence. */
    public String endpointStatus(String rootPassword) {
        for (String m : members) {
            Proc.Result r = ctl(m, "root", rootPassword, "endpoint", "status", "--cluster", "-w", "table");
            if (r.ok()) {
                return r.out();
            }
        }
        return "";
    }

    public boolean authEnabled() {
        Proc.Result r = ctl(members.getFirst(), null, null, "auth", "status");
        return r.out().contains("Authentication Status: true");
    }

    /**
     * Creates the root user and a Patroni user limited to the Patroni key prefix, then switches
     * authentication on. Patroni authenticates with that user and also presents its node
     * certificate, because client certificate authentication is mandatory on every member.
     */
    public void enableAuth(String rootPassword, String patroniPassword) {
        String m = members.getFirst();
        ctl(m, null, null, "user", "add", "root", "--new-user-password=" + rootPassword, "--interactive=false");
        ctl(m, null, null, "role", "add", "root");
        ctl(m, null, null, "user", "grant-role", "root", "root").check();
        ctl(m, null, null, "user", "add", "patroni", "--new-user-password=" + patroniPassword, "--interactive=false");
        ctl(m, null, null, "role", "add", "patroni");
        ctl(m, null, null, "role", "grant-permission", "patroni", "--prefix=true", "readwrite", "/service/").check();
        ctl(m, null, null, "user", "grant-role", "patroni", "patroni").check();
        ctl(m, null, null, "auth", "enable").check();
    }

    /** Runs etcdctl as root; for scenarios that inspect or manipulate the DCS. */
    public Proc.Result asRoot(String rootPassword, String... args) {
        return ctl(members.getFirst(), "root", rootPassword, args);
    }

    /** Runs etcdctl through a specific member, without credentials (for negative tests). */
    public Proc.Result raw(String via, String... args) {
        return ctl(via, null, null, args);
    }
}
