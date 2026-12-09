package poc.scenario.impl;

import poc.db.Db;
import poc.infra.Docker;
import poc.infra.Pgbackrest;
import poc.infra.Proc;
import poc.inventory.Inventory;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.time.Duration;
import java.util.List;

/**
 * Three layers of integrity checking, first on the healthy cluster and then on an isolated copy with
 * one deliberately corrupted page: data page checksums, B-tree and heap consistency through amcheck,
 * and verification of the backup repository. The healthy run must be clean; the corrupted copy must
 * be detected rather than read silently.
 */
public final class IntegrityChecks implements Scenario {

    static final String BTREE_CHECK = """
            select count(*) from (
              select bt_index_check(c.oid, true)
              from pg_index i
              join pg_class c on c.oid = i.indexrelid
              join pg_am a on a.oid = c.relam
              join pg_namespace n on n.oid = c.relnamespace
              where a.amname = 'btree' and c.relkind = 'i' and c.relpersistence = 'p'
                and n.nspname in ('ecif', 'poc', 'compat', 'model_cmp')) checked""";

    private final Checks checks = new Checks();

    @Override
    public void execute(ScenarioContext ctx) {
        Inventory inv = ctx.inventory();
        String site = ctx.primarySite();
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(2));
        String leader = ctx.cluster().patroni(site).leaderName();
        Docker d = ctx.cluster().docker(inv.node(leader));

        checks.expect("on".equals(d.psql(leader, "postgres", "show data_checksums").outTrim()), "data checksums enabled since initdb");
        String failures = d.psql(leader, "postgres", "select coalesce(sum(checksum_failures), 0) from pg_stat_database").outTrim();
        checks.expect("0".equals(failures), "no checksum failure recorded on the primary (" + failures + ")");
        Proc.Result amcheck = d.psql(leader, Db.DATABASE, "create extension if not exists amcheck; " + BTREE_CHECK);
        ctx.evidence("amcheck-primary.txt", amcheck.out() + amcheck.err());
        checks.expect(amcheck.ok(), "amcheck B-tree check with heap cross-check passes on " + amcheck.outTrim().lines().reduce((a, b) -> b).orElse("?") + " indexes");

        String repo = inv.repoHost(site);
        Pgbackrest br = new Pgbackrest(ctx.cluster().docker(inv.node(repo)), repo, inv.stanza());
        Proc.Result backup = br.backup("full");
        checks.expect(backup.ok(), "full backup for the repository check");
        Proc.Result verify = br.verify();
        ctx.evidence("pgbackrest-verify.txt", verify.out() + verify.err());
        checks.expect(verify.ok(), "pgBackRest verify finds the repository consistent");

        try (IsolatedRestore copy = IsolatedRestore.start(ctx, site, List.of("--type=immediate", "--target-action=promote"))) {
            String table = copy.psql(Db.DATABASE, "select c.oid::regclass from pg_class c where c.relnamespace = 'ecif'::regnamespace "
                    + "and c.relkind = 'r' order by c.relpages desc limit 1").check().outTrim();
            String file = copy.psql(Db.DATABASE, "select pg_relation_filepath('" + table + "')").check().outTrim();
            String healthy = copy.psql(Db.DATABASE, "select count(*) from " + table).outTrim();
            copy.exec("pg_ctl", "-D", IsolatedRestore.PGDATA, "-m", "fast", "-w", "stop").check();
            // One byte inside the first page changes; the page checksum no longer matches its content.
            copy.exec("sh", "-c", "printf '\\377' | dd of=" + IsolatedRestore.PGDATA + "/" + file + " bs=1 seek=4000 conv=notrunc status=none").check();
            copy.exec("pg_ctl", "-D", IsolatedRestore.PGDATA, "-l", "/var/lib/postgresql/data/restore.log", "-w", "start", "-o",
                    "-c archive_mode=off -c synchronous_standby_names= -c listen_addresses= -c ssl=off").check();
            Proc.Result read = copy.psql(Db.DATABASE, "select count(*) from " + table);
            String detected = copy.psql("postgres", "select coalesce(sum(checksum_failures), 0) from pg_stat_database").outTrim();
            ctx.metric("corrupted_table", table);
            ctx.metric("rows_before_corruption", healthy);
            ctx.metric("read_after_corruption", (read.out() + read.err()).strip());
            ctx.metric("checksum_failures_on_copy", detected);
            String serverLog = copy.serverLog();
            ctx.evidence("corrupted-copy-server.log", serverLog);
            checks.expect(!read.ok() && read.err().contains("invalid page"),
                    "reading the corrupted page fails instead of returning data")
                    .expect(serverLog.contains("page verification failed") && serverLog.contains("checksum"),
                            "the server log names the checksum mismatch as the reason")
                    .expect(!"0".equals(detected), "the checksum failure is counted in the statistics (" + detected + ")");
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
