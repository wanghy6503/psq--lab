package poc.infra;

import com.fasterxml.jackson.databind.node.ObjectNode;
import poc.db.Db;
import poc.inventory.Inventory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Brings a deployment described by an inventory up and down. Every node is an independent compose
 * project driven through the Docker context of the host it lives on; identity and sizing come from
 * a generated env file, everything else is baked into the images.
 */
public final class Cluster {

    private final Home home;
    private final Inventory inv;
    private final VersionsLock lock;
    private final Docker docker;
    private final Consumer<String> log;

    public Cluster(Home home, Inventory inv, VersionsLock lock, Docker docker, Consumer<String> log) {
        this.home = home;
        this.inv = inv;
        this.lock = lock;
        this.docker = docker;
        this.log = log;
    }

    public Inventory inventory() {
        return inv;
    }

    public Docker docker(Inventory.Node n) {
        return docker.withContext(n.context());
    }

    public Patroni patroni(String site) {
        return new Patroni(new Http(Pki.caFile(), Pki.caFile().getParent()), inv.names(site, "pg"));
    }

    // ---------------------------------------------------------------- lifecycle

    public void up(List<String> sites) {
        prepareEngine();
        log.accept("issuing certificates and credentials");
        log.accept(new Pki(inv, docker).issue());
        // The primary site first: a standby site replicates from it.
        List<String> ordered = sites.stream().sorted((x, y) -> Boolean.compare(!inv.sites().get(x).isPrimary(),
                !inv.sites().get(y).isPrimary())).toList();
        for (String site : ordered) {
            Inventory.Site s = inv.sites().get(site);
            upEtcd(site);
            if (s.isPrimary()) {
                upPg(site);
                bootstrapSecurity(site);
                upRepo(site);
            } else {
                upStandbySite(site);
            }
            configure(site);
        }
        if (inv.monitoring().enabled()) {
            upMonitoring();
        }
    }

    // ---------------------------------------------------------------- monitoring

    /**
     * Stages the monitoring configuration (static files from the project plus scrape targets and
     * the exporter credentials generated from the inventory), copies it into the configuration
     * volume and starts Prometheus, Alertmanager and the PostgreSQL exporter. Only sites whose
     * PostgreSQL nodes are running become targets, so an undeployed site raises no alerts.
     */
    public void upMonitoring() {
        Path stage = home.workDir("monitoring-stage");
        Proc.run(List.of("sh", "-c", "rm -rf '" + stage + "'/* && mkdir -p '" + stage + "'/prometheus '" + stage
                + "'/targets '" + stage + "'/alertmanager '" + stage + "'/pg-exporter && cp '"
                + home.project("infra/monitoring/prometheus.yml") + "' '" + stage + "/prometheus/' && cp -r '"
                + home.project("infra/monitoring/rules") + "' '" + home.project("infra/monitoring/rules-tests") + "' '"
                + stage + "/' && cp '" + home.project("infra/monitoring/alertmanager.yml") + "' '" + stage + "/alertmanager/'"),
                Duration.ofSeconds(30)).check();

        Map<String, List<Map<String, Object>>> targets = new LinkedHashMap<>();
        for (String job : List.of("patroni", "etcd", "postgres", "pgbackrest", "pgbouncer")) {
            targets.put(job, new ArrayList<>());
        }
        for (String site : inv.sites().keySet()) {
            boolean deployed = inv.nodes(site, "pg").stream().anyMatch(n -> "running".equals(docker(n).state(n.name())));
            if (!deployed) {
                continue;
            }
            String scope = inv.sites().get(site).scope();
            targets.get("patroni").add(group(inv.names(site, "pg"), ":8008", site, scope));
            targets.get("postgres").add(group(inv.names(site, "pg"), ":5432", site, scope));
            targets.get("etcd").add(group(inv.names(site, "etcd"), ":2381", site, "etcd-" + site));
            if (inv.repoHost(site) != null) {
                targets.get("pgbackrest").add(group(List.of("pgbr-exporter-" + site), ":9854", site, scope));
            }
            if (!inv.names(site, "pgbouncer").isEmpty()) {
                targets.get("pgbouncer").add(group(inv.names(site, "pgbouncer"), ":9127", site, scope));
            }
        }
        targets.put("prometheus", List.of(group(List.of("prometheus"), ":9090", "mgmt", "monitoring")));
        targets.put("alertmanager", List.of(group(List.of("alertmanager"), ":9093", "mgmt", "monitoring")));
        targets.forEach((job, groups) -> Json.writeFile(stage.resolve("targets/" + job + ".json"), groups));

        String exporter = """
                # Generated by the control CLI. Holds the monitoring role credentials; the volume that
                # carries this file is mounted only into the exporter container.
                auth_modules:
                  ecif:
                    type: userpass
                    userpass:
                      username: ecif_monitor
                      password: "%s"
                    options:
                      dbname: postgres
                      sslmode: verify-full
                      sslrootcert: /pki/ca.crt
                """.formatted(Pki.secret("ecif_monitor"));
        try {
            Files.writeString(stage.resolve("pg-exporter/postgres_exporter.yml"), exporter);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }

        String volume = inv.volume("monitoring-config");
        docker.ensureVolume(volume);
        docker.syncDirToVolume(stage, volume, Images.TOOLS);

        Map<String, String> env = new LinkedHashMap<>();
        Path envFile = home.work("env/monitoring.env");
        env.put("PROJECT", inv.prefix() + "-monitoring");
        env.put("PREFIX", inv.prefix());
        env.put("ENV_FILE", envFile.toString());
        env.put("PROMETHEUS_IMAGE", lock.text("third_party_images.prometheus"));
        env.put("ALERTMANAGER_IMAGE", lock.text("third_party_images.alertmanager"));
        env.put("POSTGRES_EXPORTER_IMAGE", lock.text("third_party_images.postgres_exporter"));
        env.put("MEM_LIMIT", inv.resources("monitoring").memoryMb() + "m");
        env.put("CPUS", String.format(Locale.ROOT, "%.2f", inv.resources("monitoring").cpus()));
        env.put("NET_MGMT", inv.network("mgmt"));
        writeEnv(envFile, env);
        log.accept("starting monitoring");
        docker.compose(home.project("infra/compose/monitoring.yaml"), envFile, inv.prefix() + "-monitoring",
                Duration.ofMinutes(5), "up", "-d", "--pull", "missing").check();
        // Prometheus re-reads file-based targets on change, but rules only on reload.
        new Http(null).send("POST", "http://prometheus:9090/-/reload", null, null, null);
    }

    private static Map<String, Object> group(List<String> hosts, String port, String site, String cluster) {
        Map<String, Object> g = new LinkedHashMap<>();
        g.put("targets", hosts.stream().map(h -> h + port).toList());
        g.put("labels", Map.of("site", site, "cluster", cluster));
        return g;
    }

    public void prepareEngine() {
        inv.networks().values().forEach(docker::ensureNetwork);
        docker.attachSelf(inv.network("client"));
        docker.ensureVolume(inv.volume("pki"));
        docker.ensureVolume(inv.volume("secrets"));
    }

    void upEtcd(String site) {
        List<Inventory.Node> members = inv.nodes(site, "etcd");
        String initial = members.stream().map(m -> m.name() + "=https://" + m.name() + ":2380").collect(Collectors.joining(","));
        for (Inventory.Node m : members) {
            Map<String, String> env = commonEnv(m, lock.text("third_party_images.etcd"));
            env.put("ETCD_NAME", m.name());
            env.put("ETCD_DATA_DIR", "/var/lib/etcd/data");
            env.put("ETCD_INITIAL_CLUSTER", initial);
            env.put("ETCD_INITIAL_CLUSTER_STATE", "new");
            env.put("ETCD_INITIAL_CLUSTER_TOKEN", inv.prefix() + "-" + inv.sites().get(site).scope());
            env.put("ETCD_LISTEN_CLIENT_URLS", "https://0.0.0.0:2379");
            env.put("ETCD_ADVERTISE_CLIENT_URLS", "https://" + m.name() + ":2379");
            env.put("ETCD_LISTEN_PEER_URLS", "https://0.0.0.0:2380");
            env.put("ETCD_INITIAL_ADVERTISE_PEER_URLS", "https://" + m.name() + ":2380");
            env.put("ETCD_LISTEN_METRICS_URLS", "http://0.0.0.0:2381");
            env.put("ETCD_CERT_FILE", "/pki/node.crt");
            env.put("ETCD_KEY_FILE", "/pki/node.key");
            env.put("ETCD_TRUSTED_CA_FILE", "/pki/ca.crt");
            env.put("ETCD_CLIENT_CERT_AUTH", "true");
            env.put("ETCD_PEER_CERT_FILE", "/pki/node.crt");
            env.put("ETCD_PEER_KEY_FILE", "/pki/node.key");
            env.put("ETCD_PEER_TRUSTED_CA_FILE", "/pki/ca.crt");
            env.put("ETCD_PEER_CLIENT_CERT_AUTH", "true");
            env.put("ETCD_AUTO_COMPACTION_MODE", "periodic");
            env.put("ETCD_AUTO_COMPACTION_RETENTION", "1h");
            env.put("ETCD_LOG_LEVEL", "warn");
            composeUp(m, "etcd.yaml", env);
        }
        Etcd etcd = new Etcd(docker(members.getFirst()), inv.names(site, "etcd"));
        waitFor("etcd site " + site + " healthy", Duration.ofSeconds(90), etcd::healthy);
        if (!etcd.authEnabled()) {
            log.accept("enabling etcd authentication for site " + site);
            etcd.enableAuth(Pki.secret("etcd-root"), Pki.secret("etcd-patroni"));
        }
    }

    void upPg(String site) {
        Inventory.Site s = inv.sites().get(site);
        String etcdHosts = inv.names(site, "etcd").stream().map(e -> e + ":2379").collect(Collectors.joining(","));
        for (Inventory.Node n : inv.nodes(site, "pg")) {
            Map<String, String> env = commonEnv(n, Images.pgNode(inv.track()));
            env.put("PATRONI_NAME", n.name());
            env.put("PATRONI_SCOPE", s.scope());
            env.put("PATRONI_RESTAPI_CONNECT_ADDRESS", n.name() + ":8008");
            env.put("PATRONI_POSTGRESQL_CONNECT_ADDRESS", n.name() + ":5432");
            env.put("PATRONI_ETCD3_HOSTS", etcdHosts);
            env.put("PGBR_REPO_HOST", inv.repoHost(site));
            env.put("PGBR_TLS_CLIENTS", inv.repoHost(site));
            composeUp(n, "pg-node.yaml", env);
        }
        waitHealthy(site, Duration.ofMinutes(4));
    }

    /**
     * Disaster-recovery site: a Patroni standby cluster whose standby leader streams from the hosts
     * of the site it replicates from through a permanent physical slot that Patroni keeps on every
     * member of that site, so the slot survives failovers there. Missing WAL is fetched from the
     * replicated site's repository. The site accepts no writes until a controlled takeover.
     */
    void upStandbySite(String site) {
        Inventory.Site s = inv.sites().get(site);
        String upstream = s.replicateFrom();
        String slot = slotFor(site);
        Patroni up = patroni(upstream);
        Http.Response r = up.patchConfig("{\"slots\": {\"" + slot + "\": {\"type\": \"physical\"}}}");
        if (r == null || !r.ok()) {
            throw new IllegalStateException("cannot declare permanent slot " + slot + ": " + (r == null ? "no answer" : r.body()));
        }
        String leader = up.leaderName();
        waitFor("slot " + slot + " on " + leader, Duration.ofSeconds(60), () -> "1".equals(
                docker(inv.node(leader)).psql(leader, "postgres", "select count(*) from pg_replication_slots where slot_name = '" + slot + "'").outTrim()));

        String etcdHosts = inv.names(site, "etcd").stream().map(e -> e + ":2379").collect(Collectors.joining(","));
        for (Inventory.Node n : inv.nodes(site, "pg")) {
            Map<String, String> env = commonEnv(n, Images.pgNode(inv.track()));
            env.put("PATRONI_NAME", n.name());
            env.put("PATRONI_SCOPE", s.scope());
            env.put("PATRONI_RESTAPI_CONNECT_ADDRESS", n.name() + ":8008");
            env.put("PATRONI_POSTGRESQL_CONNECT_ADDRESS", n.name() + ":5432");
            env.put("PATRONI_ETCD3_HOSTS", etcdHosts);
            env.put("PGPOC_STANDBY_HOSTS", String.join(",", inv.names(upstream, "pg")));
            env.put("PGPOC_STANDBY_SLOT", slot);
            String repo = inv.repoHost(site) != null ? inv.repoHost(site) : inv.repoHost(upstream);
            env.put("PGBR_REPO_HOST", repo);
            env.put("PGBR_TLS_CLIENTS", repo);
            composeUp(n, "pg-node.yaml", env);
        }
        waitHealthy(site, Duration.ofMinutes(6));
    }

    public static String slotFor(String standbySite) {
        return "ecif_dr_" + standbySite;
    }

    /**
     * Waits until the site has one leader and every member runs. A primary site must also have at
     * least one synchronous standby; a standby site has a standby leader and streaming replicas.
     */
    public void waitHealthy(String site, Duration timeout) {
        Patroni p = patroni(site);
        int expected = inv.nodes(site, "pg").size();
        boolean standbySite = !inv.sites().get(site).isPrimary() && !isPromoted(site);
        waitFor("Patroni cluster " + site + " healthy", timeout, () -> {
            for (Inventory.Node n : inv.nodes(site, "pg")) {
                if ("exited".equals(docker(n).state(n.name()))) {
                    throw new FatalWait(n.name() + " exited:\n" + docker(n).run("logs", "--tail", "15", n.name()).err());
                }
            }
            List<Patroni.Member> ms = p.members();
            long leaders = ms.stream().filter(Patroni.Member::isLeader).count();
            long running = ms.stream().filter(Patroni.Member::isRunning).count();
            long sync = ms.stream().filter(m -> m.role().contains("sync") || m.role().contains("quorum")).count();
            return ms.size() == expected && leaders == 1 && running == expected && (expected == 1 || standbySite || sync >= 1);
        });
    }

    /** True when a standby site has been taken over (its leader is a regular, writable leader). */
    public boolean isPromoted(String site) {
        try {
            return patroni(site).members().stream().anyMatch(m -> "leader".equals(m.role()));
        } catch (RuntimeException e) {
            return false;
        }
    }

    void bootstrapSecurity(String site) {
        String leader = patroni(site).leaderName();
        log.accept("creating database and monitoring role on " + leader);
        try (Connection c = Db.connect(List.of(leader), "postgres", "postgres", "primary");
             Statement st = c.createStatement()) {
            c.setAutoCommit(true);
            if (!exists(st, "select 1 from pg_database where datname = '" + Db.DATABASE + "'")) {
                st.execute("create database " + Db.DATABASE);
            }
            if (!exists(st, "select 1 from pg_roles where rolname = 'ecif_monitor'")) {
                st.execute("create role ecif_monitor login");
            }
            st.execute("grant pg_monitor to ecif_monitor");
            if (!Db.passwordCurrent(List.of(leader), "ecif_monitor")) {
                Db.setPassword(c, "ecif_monitor", Pki.secret("ecif_monitor"));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("security bootstrap failed on " + leader + ": " + e.getMessage(), e);
        }
    }

    private static boolean exists(Statement st, String sql) throws SQLException {
        try (var rs = st.executeQuery(sql)) {
            return rs.next();
        }
    }

    void upRepo(String site) {
        String repo = inv.repoHost(site);
        if (repo == null) {
            return;
        }
        Inventory.Node n = inv.node(repo);
        Map<String, String> env = commonEnv(n, Images.REPO);
        List<String> pgs = inv.names(site, "pg");
        env.put("PGBR_PG_HOSTS", String.join(" ", pgs));
        // Every PostgreSQL node of the deployment may fetch WAL from this repository, so a standby
        // site can fill replication gaps from it; only this site's nodes are backup sources.
        env.put("PGBR_TLS_CLIENTS", String.join(",", inv.names(null, "pg")) + ",restore-" + site);
        composeUp(n, "repo.yaml", env);
        Pgbackrest br = new Pgbackrest(docker(n), repo, inv.stanza());
        waitFor("pgBackRest repository " + repo + " answering", Duration.ofSeconds(60), () -> br.info().ok());
        // Nodes keep retrying archive-push until the stanza exists and hold the archive lock while
        // they do, so stanza creation is retried until it wins the lock.
        waitFor("pgBackRest stanza-create", Duration.ofSeconds(90), () -> br.stanzaCreate().ok());
        log.accept("pgBackRest stanza " + inv.stanza() + " present on " + repo);
        Proc.Result check = null;
        for (int i = 0; i < 3 && (check == null || !check.ok()); i++) {
            check = br.check();
        }
        if (!check.ok()) {
            throw new IllegalStateException("pgBackRest check failed: " + (check.out() + check.err()).strip());
        }
        log.accept("pgBackRest check passed: WAL archiving to " + repo + " works");
    }

    /** Applies inventory-derived parameters to the DCS and restarts members that need it. */
    public void configure(String site) {
        Inventory.Resources r = inv.resources("pg");
        int mem = r.memoryMb();
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("shared_buffers", (mem / 4) + "MB");
        params.put("effective_cache_size", (mem * 6 / 10) + "MB");
        params.put("maintenance_work_mem", Math.max(64, mem / 20) + "MB");
        params.put("work_mem", "4MB");
        params.put("max_wal_size", "1GB");
        params.put("min_wal_size", "256MB");
        params.put("checkpoint_completion_target", 0.9);
        params.put("huge_pages", "off");
        params.put("max_worker_processes", Math.max(8, (int) Math.ceil(r.cpus() * 4)));
        ObjectNode body = Json.MAPPER.createObjectNode();
        body.putObject("postgresql").set("parameters", Json.MAPPER.valueToTree(params));
        Patroni p = patroni(site);
        Http.Response resp = p.patchConfig(Json.compact(body));
        if (resp == null || !resp.ok()) {
            throw new IllegalStateException("PATCH /config failed: " + (resp == null ? "no answer" : resp.status() + " " + resp.body()));
        }
        log.accept("dynamic configuration applied to site " + site + ": " + params);
        // Patroni marks members pending a restart within one loop interval.
        sleep(Duration.ofSeconds(12));
        String leader = p.leaderName();
        List<Patroni.Member> pending = p.members().stream().filter(Patroni.Member::pendingRestart).toList();
        for (Patroni.Member m : pending.stream().filter(m -> !m.name().equals(leader)).toList()) {
            log.accept("restarting " + m.name() + " to apply pending parameters");
            p.restart(m.name(), true);
            waitHealthy(site, Duration.ofMinutes(2));
        }
        if (pending.stream().anyMatch(m -> m.name().equals(leader))) {
            log.accept("restarting leader " + leader + " to apply pending parameters");
            p.restart(leader, true);
            waitHealthy(site, Duration.ofMinutes(2));
        }
    }

    // ---------------------------------------------------------------- teardown

    public void down() {
        for (Inventory.Node n : reversed(inv.nodes())) {
            Path env = envFile(n);
            if (Files.exists(env)) {
                docker(n).compose(composeFile(n), env, project(n), Duration.ofMinutes(3), "stop");
            }
        }
    }

    /** Removes every container, volume and network of the deployment, including certificates. */
    public void destroy() {
        for (Inventory.Node n : reversed(inv.nodes())) {
            Path env = envFile(n);
            if (Files.exists(env)) {
                docker(n).compose(composeFile(n), env, project(n), Duration.ofMinutes(3), "down", "-v", "--remove-orphans");
            }
            docker(n).run("rm", "-f", n.name());
            docker(n).run("volume", "rm", "-f", inv.volume(n.name() + "-data"));
        }
        Path monEnv = home.work("env/monitoring.env");
        if (Files.exists(monEnv)) {
            docker.compose(home.project("infra/compose/monitoring.yaml"), monEnv, inv.prefix() + "-monitoring",
                    Duration.ofMinutes(2), "down", "-v");
        }
        // The harness itself mounts the certificate and credential volumes, so they are emptied
        // rather than removed; the next `up` issues a fresh CA and fresh credentials.
        docker.run(Duration.ofMinutes(1), List.of("run", "--rm", "-v", inv.volume("pki") + ":/pki", "-v",
                inv.volume("secrets") + ":/secrets", Images.TOOLS, "sh", "-c",
                "find /pki /secrets -mindepth 1 -delete"));
        for (String v : List.of("monitoring-config", "prometheus-data")) {
            docker.run("volume", "rm", "-f", inv.volume(v));
        }
        docker.detachSelf(inv.network("client"));
        inv.networks().forEach((role, name) -> {
            if (!"mgmt".equals(role)) {
                docker.run("network", "rm", name);
            }
        });
    }

    // ---------------------------------------------------------------- status

    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, String> containers = new LinkedHashMap<>();
        for (Inventory.Node n : inv.nodes()) {
            containers.put(n.name(), docker(n).state(n.name()));
        }
        out.put("containers", containers);
        for (String site : inv.sites().keySet()) {
            if (inv.nodes(site, "pg").stream().noneMatch(n -> "running".equals(containers.get(n.name())))) {
                continue;
            }
            out.put("patroni_" + site, patroni(site).members());
            List<Inventory.Node> etcd = inv.nodes(site, "etcd");
            out.put("etcd_" + site + "_healthy", new Etcd(docker(etcd.getFirst()), inv.names(site, "etcd")).healthy());
        }
        return out;
    }

    // ---------------------------------------------------------------- helpers

    private Map<String, String> commonEnv(Inventory.Node n, String image) {
        Inventory.Resources r = inv.resources(n.kind());
        Map<String, String> env = new LinkedHashMap<>();
        env.put("PROJECT", project(n));
        env.put("PREFIX", inv.prefix());
        env.put("IMAGE", image);
        env.put("NODE", n.name());
        env.put("SITE", n.site());
        env.put("ENV_FILE", envFile(n).toString());
        env.put("MEM_LIMIT", r.memoryMb() + "m");
        env.put("CPUS", String.format(Locale.ROOT, "%.2f", r.cpus()));
        env.put("NET_SITE", inv.siteNetwork(n.site()));
        env.put("NET_WAN", inv.network("wan"));
        env.put("NET_MGMT", inv.network("mgmt"));
        env.put("NET_CLIENT", inv.network("client"));
        return env;
    }

    private void composeUp(Inventory.Node n, String file, Map<String, String> env) {
        Path envFile = envFile(n);
        writeEnv(envFile, env);
        log.accept("starting " + n.name());
        docker(n).compose(home.project("infra/compose/" + file), envFile, project(n), Duration.ofMinutes(3),
                "up", "-d", "--no-build", "--pull", "missing").check();
    }

    public Path envFile(Inventory.Node n) {
        return home.work("env/" + n.name() + ".env");
    }

    private Path composeFile(Inventory.Node n) {
        return home.project("infra/compose/" + switch (n.kind()) {
            case "pg" -> "pg-node.yaml";
            case "etcd" -> "etcd.yaml";
            case "repo" -> "repo.yaml";
            case "pgbouncer" -> "pgbouncer.yaml";
            default -> throw new IllegalArgumentException("unknown kind " + n.kind());
        });
    }

    private String project(Inventory.Node n) {
        return inv.prefix() + "-" + n.name();
    }

    static void writeEnv(Path file, Map<String, String> env) {
        String text = env.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining("\n")) + "\n";
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static <T> List<T> reversed(List<T> l) {
        List<T> r = new ArrayList<>(l);
        java.util.Collections.reverse(r);
        return r;
    }

    public void waitFor(String what, Duration timeout, BooleanSupplier condition) {
        Instant deadline = Instant.now().plus(timeout);
        while (true) {
            try {
                if (condition.getAsBoolean()) {
                    return;
                }
            } catch (FatalWait e) {
                throw new IllegalStateException("gave up waiting for " + what + ": " + e.getMessage(), e);
            } catch (RuntimeException e) {
                // A component that is still starting may refuse connections; keep polling.
            }
            if (Instant.now().isAfter(deadline)) {
                throw new IllegalStateException("timed out after " + timeout.toSeconds() + "s waiting for " + what);
            }
            sleep(Duration.ofSeconds(2));
        }
    }

    /** Thrown from a wait condition when waiting longer cannot help (for example a container exited). */
    public static final class FatalWait extends RuntimeException {
        public FatalWait(String message) {
            super(message);
        }
    }

    public static void sleep(Duration d) {
        try {
            Thread.sleep(d);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }
}
