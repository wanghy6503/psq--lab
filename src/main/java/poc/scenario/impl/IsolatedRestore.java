package poc.scenario.impl;

import poc.db.Db;
import poc.infra.Docker;
import poc.infra.Images;
import poc.infra.Proc;
import poc.inventory.Inventory;
import poc.scenario.ScenarioContext;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * A PostgreSQL instance restored from the site's repository into its own container and volume. It
 * shares nothing with the cluster except read access to the repository: archiving stays off and
 * synchronous replication is cleared, so the copy can never write into the shared repository or wait
 * for standbys that belong to the real cluster. It listens on its Unix socket only.
 */
final class IsolatedRestore implements AutoCloseable {

    static final String PGDATA = "/var/lib/postgresql/data/pgdata";

    private final ScenarioContext ctx;
    private final Docker docker;
    private final String name;
    private final String volume;

    private IsolatedRestore(ScenarioContext ctx, Docker docker, String name, String volume) {
        this.ctx = ctx;
        this.docker = docker;
        this.name = name;
        this.volume = volume;
    }

    /**
     * Restores with the given pgBackRest options (backup set, recovery type and target) and waits
     * until the instance has left recovery. Restore and start-up logs become evidence.
     */
    static IsolatedRestore start(ScenarioContext ctx, String site, List<String> restoreOptions) {
        Inventory inv = ctx.inventory();
        String repo = inv.repoHost(site);
        Docker docker = ctx.cluster().docker(inv.node(repo));
        String name = inv.prefix() + "-restore-" + site;
        IsolatedRestore r = new IsolatedRestore(ctx, docker, name, name + "-data");
        r.close();
        try {
            restore(ctx, inv, site, repo, docker, r, restoreOptions);
            return r;
        } catch (RuntimeException e) {
            // A half-built copy is removed so it cannot outlive the scenario that started it.
            r.close();
            throw e;
        }
    }

    private static void restore(ScenarioContext ctx, Inventory inv, String site, String repo, Docker docker, IsolatedRestore r,
                                List<String> restoreOptions) {
        String name = r.name;
        docker.run(Duration.ofMinutes(2), List.of("run", "-d", "--name", name, "--hostname", "restore-" + site,
                "--network", inv.siteNetwork(site), "--memory", "512m", "--label", "pgpoc.kind=restore-check",
                "--mount", "type=volume,src=" + r.volume + ",dst=/var/lib/postgresql/data",
                "--mount", "type=volume,src=" + inv.volume("pki") + ",dst=/pki,readonly,volume-subpath=restore-" + site,
                "--entrypoint", "sleep", Images.pgNode(inv.track()), "infinity")).check();
        docker.exec(name, "sh", "-c", "printf '[global]\\nrepo1-host=" + repo + "\\n' > /etc/pgbackrest/conf.d/node.conf").check();

        Instant t0 = Instant.now();
        List<String> cmd = new ArrayList<>(List.of("pgbackrest", "--stanza=" + inv.stanza()));
        cmd.addAll(restoreOptions);
        cmd.addAll(List.of("--archive-mode=off", "restore"));
        Proc.Result restore = docker.exec(name, Duration.ofMinutes(30), null, List.of(), cmd.toArray(String[]::new));
        ctx.evidence("restore.log", restore.out() + restore.err());
        restore.check();
        Proc.Result start = docker.exec(name, Duration.ofMinutes(10), null, List.of(),
                "pg_ctl", "-D", PGDATA, "-l", "/var/lib/postgresql/data/restore.log", "-w", "-t", "600", "start", "-o",
                "-c archive_mode=off -c synchronous_standby_names= -c listen_addresses= -c ssl=off");
        ctx.evidence("pg_ctl-start.log", start.out() + start.err());
        start.check();
        ctx.cluster().waitFor("restored instance promoted", Duration.ofMinutes(5),
                () -> "f".equals(docker.psql(name, Db.DATABASE, "select pg_is_in_recovery()").outTrim()));
        ctx.metric("restore_to_ready_s", Duration.between(t0, Instant.now()).toMillis() / 1000.0);
    }

    Proc.Result psql(String database, String sql) {
        return docker.psql(name, database, sql);
    }

    Proc.Result exec(String... command) {
        return docker.exec(name, Duration.ofMinutes(5), null, List.of(), command);
    }

    /** Restarts the instance, for checks that must read pages from disk rather than from memory. */
    void restart() {
        exec("pg_ctl", "-D", PGDATA, "-m", "fast", "-w", "stop").check();
        exec("pg_ctl", "-D", PGDATA, "-l", "/var/lib/postgresql/data/restore.log", "-w", "start", "-o",
                "-c archive_mode=off -c synchronous_standby_names= -c listen_addresses= -c ssl=off").check();
    }

    String serverLog() {
        return exec("cat", "/var/lib/postgresql/data/restore.log").out();
    }

    @Override
    public void close() {
        docker.run("rm", "-f", name);
        docker.run("volume", "rm", "-f", volume);
    }
}
