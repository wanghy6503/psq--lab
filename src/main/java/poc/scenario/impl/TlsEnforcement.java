package poc.scenario.impl;

import poc.db.Db;
import poc.infra.Docker;
import poc.infra.Etcd;
import poc.infra.Http;
import poc.infra.Images;
import poc.infra.Pki;
import poc.infra.Proc;
import poc.inventory.Inventory;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every channel must refuse clients that do not meet the TLS policy: PostgreSQL (no plain text,
 * untrusted CA, wrong host name), the Patroni REST API (no plain HTTP, no unauthenticated changes),
 * etcd (client certificate and credentials mandatory) and the pgBackRest TLS server (only listed
 * certificate names). A positive control on each channel proves the refusals come from the policy.
 */
public final class TlsEnforcement implements Scenario {

    private final Map<String, String> observations = new LinkedHashMap<>();
    private final Checks checks = new Checks();

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        Inventory inv = ctx.inventory();
        String site = ctx.primarySite();
        String leader = ctx.cluster().patroni(site).leaderName();
        String pw = Pki.secret("ecif_monitor");

        // PostgreSQL ------------------------------------------------------------------
        String ok = attempt(() -> {
            try (Connection c = DriverManager.getConnection(Db.url(List.of(leader), 5432, "postgres", "any"), Db.credentials("ecif_monitor"));
                 Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("select ssl, version from pg_stat_ssl where pid = pg_backend_pid()")) {
                rs.next();
                return "ssl=" + rs.getBoolean(1) + " " + rs.getString(2);
            }
        });
        observations.put("pg verify-full with deployment CA", ok);
        checks.expect(ok.startsWith("OK ssl=true"), "PostgreSQL accepts verify-full TLS with the deployment CA");

        String plain = attempt(() -> connect("jdbc:postgresql://" + leader + ":5432/postgres?sslmode=disable", pw));
        observations.put("pg plain text", plain);
        checks.expect(plain.startsWith("REFUSED") && plain.contains("pg_hba.conf rejects connection") && plain.contains("no encryption"),
                "PostgreSQL refuses plain-text connections through the hostnossl reject rule");

        String rogue = attempt(() -> connect("jdbc:postgresql://" + leader + ":5432/postgres?sslmode=verify-full&sslrootcert=/etc/ssl/certs/ca-certificates.crt", pw));
        observations.put("pg verify-full with an unrelated CA bundle", rogue);
        checks.expect(rogue.startsWith("REFUSED"), "client refuses a server certificate from an untrusted CA");

        Docker d = ctx.cluster().docker(inv.node(leader));
        String ip = d.inspect(leader).path("NetworkSettings").path("Networks").path(inv.network("client")).path("IPAddress").asText();
        String byIp = attempt(() -> connect("jdbc:postgresql://" + ip + ":5432/postgres?sslmode=verify-full&sslrootcert=" + Pki.caFile(), pw));
        observations.put("pg verify-full by IP " + ip, byIp);
        checks.expect(byIp.startsWith("REFUSED"), "client refuses a certificate whose names do not match the host");
        String byIpCa = attempt(() -> connect("jdbc:postgresql://" + ip + ":5432/postgres?sslmode=verify-ca&sslrootcert=" + Pki.caFile(), pw));
        observations.put("pg verify-ca by IP " + ip, byIpCa);
        checks.expect(byIpCa.startsWith("OK"), "the same address passes when only the CA is checked (host name was the reason)");

        // Patroni REST -----------------------------------------------------------------
        Http trusted = new Http(Pki.caFile());
        Http untrusted = new Http(null);
        Http.Response tls = trusted.get("https://" + leader + ":8008/patroni");
        observations.put("patroni https GET", tls.status() + "");
        checks.expect(tls.ok(), "Patroni REST answers over TLS");
        Http.Response http = untrusted.get("http://" + leader + ":8008/patroni");
        observations.put("patroni plain http GET", http.status() + " " + abbreviate(http.body()));
        checks.expect(!http.ok(), "Patroni REST refuses plain HTTP");
        Http.Response wrongCa = untrusted.get("https://" + leader + ":8008/patroni");
        observations.put("patroni https with default trust store", wrongCa.status() + " " + abbreviate(wrongCa.body()));
        checks.expect(wrongCa.status() == -1, "Patroni certificate is not trusted outside the deployment CA");
        Http.Response restNoCert = trusted.send("POST", "https://" + leader + ":8008/restart", "{\"restart_pending\":true}", null, null);
        observations.put("patroni POST /restart without client certificate", restNoCert.status() + " " + abbreviate(restNoCert.body()));
        checks.expect(restNoCert.status() == 403, "Patroni refuses state changes without a client certificate");
        Http withCert = new Http(Pki.caFile(), Pki.caFile().getParent());
        Http.Response noAuth = withCert.send("POST", "https://" + leader + ":8008/restart", "{\"restart_pending\":true}", null, null);
        observations.put("patroni POST /restart with client certificate but no credentials", noAuth.status() + "");
        checks.expect(noAuth.status() == 401, "Patroni refuses state changes without credentials even with a valid certificate");

        // etcd -------------------------------------------------------------------------
        List<String> members = inv.names(site, "etcd");
        Docker ed = ctx.cluster().docker(inv.node(members.getFirst()));
        Proc.Result noCert = ed.exec(members.getFirst(), Duration.ofSeconds(20), null, List.of(),
                "/usr/local/bin/etcdctl", "--endpoints=https://" + members.getFirst() + ":2379", "--cacert=/pki/ca.crt",
                "--command-timeout=5s", "get", "--prefix", "/service/");
        observations.put("etcd without client certificate", noCert.exit() + " " + abbreviate(noCert.err()));
        checks.expect(!noCert.ok(), "etcd refuses clients without a certificate");
        Proc.Result noUser = new Etcd(ed, members).raw(members.getFirst(), "get", "--prefix", "/service/");
        observations.put("etcd with certificate but no credentials", noUser.exit() + " " + abbreviate(noUser.err()));
        checks.expect(!noUser.ok() && noUser.err().contains("permission denied"), "etcd requires credentials in addition to the certificate");

        // pgBackRest TLS server ----------------------------------------------------------
        String repo = inv.repoHost(site);
        Docker rd = ctx.cluster().docker(inv.node(repo));
        Proc.Result stranger = rd.run(Duration.ofMinutes(1), List.of("run", "--rm", "--network", inv.siteNetwork(site),
                "--mount", "type=volume,src=" + inv.volume("pki") + ",dst=/pki,readonly,volume-subpath=pg-exporter",
                "--user", "65534:65534", "--entrypoint", "pgbackrest", Images.pgNode(inv.track()),
                "--stanza=" + inv.stanza(), "--repo1-host=" + repo, "--log-level-console=error", "--log-level-file=off", "--config-include-path=/tmp", "info"));
        observations.put("pgBackRest with an unlisted certificate name", stranger.exit() + " " + abbreviate(stranger.out() + stranger.err()));
        // `info` reports a repository it cannot reach in its status line and still exits 0.
        checks.expect((stranger.out() + stranger.err()).contains("access denied"),
                "pgBackRest repository refuses certificates that are not listed");
        Proc.Result member = d.exec(leader, "pgbackrest", "--stanza=" + inv.stanza(), "info");
        observations.put("pgBackRest from a cluster member", member.exit() + "");
        checks.expect(member.ok(), "pgBackRest repository accepts a listed cluster member");

        ctx.evidenceJson("observations.json", observations);
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }

    private static String connect(String url, String password) throws SQLException {
        java.util.Properties p = new java.util.Properties();
        p.setProperty("user", "ecif_monitor");
        p.setProperty("password", password);
        p.setProperty("connectTimeout", "5");
        DriverManager.getConnection(url, p).close();
        return "connected";
    }

    private interface Attempt {
        String run() throws Exception;
    }

    private static String attempt(Attempt a) {
        try {
            return "OK " + a.run();
        } catch (Exception e) {
            return "REFUSED " + e.getClass().getSimpleName() + ": " + abbreviate(String.valueOf(e.getMessage()));
        }
    }

    private static String abbreviate(String s) {
        String t = s.strip().replace('\n', ' ');
        return t.length() > 240 ? t.substring(0, 240) + "..." : t;
    }
}
