package poc.scenario.functional;

import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * History is kept one month per partition, so ageing it out is a catalogue operation rather than a
 * long delete. This checks the three things that has to buy: a query for one month reads one month,
 * a row with no month to go to is refused rather than filed somewhere wrong, and removing a month
 * leaves the rest of the table working.
 *
 * <p>The month that is removed here is one this scenario created in the far future and filled with
 * its own probe row, so no history the rest of the suite depends on is touched. The retention sweep
 * itself is run against the receipt table, whose contents belong to the scenarios.
 *
 * <p>Nothing in the database creates next month's partition on its own; that is work for whatever
 * runs the schedule, and the absence of it is recorded here as a limitation rather than discovered
 * later as an outage.
 */
public final class PartitionRetention implements Scenario {

    private static final String AUDIT = "poc.customer_attr_audit";
    private static final String PROBE_CUSTOMER = "P:T9PART";

    private final Checks checks = new Checks();
    private final Map<String, Object> report = new LinkedHashMap<>();
    private Instant futureMonth;

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        futureMonth = Instant.now().atOffset(ZoneOffset.UTC).toLocalDate()
                .withDayOfMonth(1).plusMonths(30).atStartOfDay().toInstant(ZoneOffset.UTC);

        try (Connection su = Fx.as(ctx, "postgres"); Connection ro = Fx.as(ctx, "ecif_ro")) {
            List<Map<String, Object>> months = Fx.rows(ro, MONTHLY_ROWS, AUDIT);
            report.put("rows_per_month_before", months);
            long monthsWithRows = months.stream()
                    .filter(m -> ((Number) m.get("rows")).longValue() > 0).count();
            report.put("months_holding_history", monthsWithRows);
            checks.expect(monthsWithRows >= 4,
                    "the history spans at least four months: " + monthsWithRows);

            // A query for one month must read one month.
            String single = "SELECT count(*) FROM " + AUDIT + " WHERE at >= ? AND at < ?";
            Map<String, Object> busiest = months.stream()
                    .max((a, b) -> Long.compare(((Number) a.get("rows")).longValue(),
                            ((Number) b.get("rows")).longValue())).orElseThrow();
            Instant from = Instant.parse(String.valueOf(busiest.get("month")).substring(0, 10) + "T00:00:00Z");
            Instant to = from.atOffset(ZoneOffset.UTC).toLocalDate().plusMonths(1)
                    .atStartOfDay().toInstant(ZoneOffset.UTC);
            Object onePlan = Fx.explain(ro, single, from, to);
            Object allPlan = Fx.explain(ro, "SELECT count(*) FROM " + AUDIT);
            report.put("single_month_plan", onePlan);
            report.put("whole_table_plan", allPlan);
            int scannedForOne = countScans(onePlan);
            int scannedForAll = countScans(allPlan);
            report.put("partitions_read_for_one_month", scannedForOne);
            report.put("partitions_read_for_the_whole_table", scannedForAll);
            checks.expect(scannedForOne == 1,
                    "a query for one month reads one partition: " + scannedForOne);
            checks.expect(scannedForAll > scannedForOne,
                    "a query for everything reads them all: " + scannedForAll);
            ctx.metric("partitions_read_for_one_month", scannedForOne);

            // A row whose month does not exist has to be refused.
            String partition = partitionName(su, AUDIT, futureMonth);
            report.put("month_removed_for_the_test", partition);
            Fx.exec(su, "ALTER TABLE " + AUDIT + " DETACH PARTITION poc." + partition);
            Fx.exec(su, "DROP TABLE poc." + partition);
            String refused = Fx.attempt(() -> insertProbe(su, futureMonth));
            report.put("write_with_no_month_to_go_to", refused);
            checks.safety(refused.startsWith("23514"),
                    "a row whose month is not there is refused rather than filed somewhere else: " + refused);
            long misfiled = Fx.scalarLong(ro,
                    "SELECT count(*) FROM " + AUDIT + " WHERE cust_id = ?", PROBE_CUSTOMER);
            checks.safety(misfiled == 0, "the refused row is nowhere in the table");

            // Put it back and prove the write now lands in it.
            Fx.scalar(su, "SELECT poc.ensure_month_partitions(?::regclass, ?, 1)", AUDIT, futureMonth);
            String accepted = Fx.attempt(() -> insertProbe(su, futureMonth));
            report.put("write_after_the_month_was_created", accepted);
            checks.expect("OK".equals(accepted),
                    "once the month exists the same row is accepted: " + accepted);
            String landedIn = Fx.scalarText(ro,
                    "SELECT tableoid::regclass::text FROM " + AUDIT + " WHERE cust_id = ?", PROBE_CUSTOMER);
            report.put("probe_landed_in", landedIn);
            checks.expect(landedIn != null && landedIn.endsWith(partition),
                    "the row landed in the month it belongs to: " + landedIn);

            // Detaching a month while a reader is working, and how long that waits.
            report.put("detach_under_a_reader", detachUnderReader(ctx, su, partition));

            // The retention sweep, on the table whose history belongs to the scenarios.
            List<Map<String, Object>> wouldDrop = Fx.rows(su,
                    "SELECT * FROM poc.drop_expired_partitions('poc.operation_receipt'::regclass, 6, true)"
                    + " ORDER BY partition_month");
            report.put("retention_preview", wouldDrop);
            long receiptsAtRisk = Fx.scalarLong(ro,
                    "SELECT count(*) FROM poc.operation_receipt WHERE request_time < "
                    + " (date_trunc('month', now() AT TIME ZONE 'UTC') - interval '6 months') AT TIME ZONE 'UTC'");
            report.put("receipts_older_than_the_policy", receiptsAtRisk);
            List<Map<String, Object>> dropped = Fx.rows(su,
                    "SELECT * FROM poc.drop_expired_partitions('poc.operation_receipt'::regclass, 6, false)"
                    + " ORDER BY partition_month");
            report.put("retention_applied", dropped);
            checks.expect(dropped.size() == wouldDrop.size(),
                    "the sweep removed exactly the months it said it would: "
                    + dropped.size() + " against " + wouldDrop.size());

            List<Map<String, Object>> remaining = Fx.rows(ro, MONTHS, "poc.operation_receipt");
            report.put("months_remaining", remaining);
            String cutoff = Fx.scalarText(ro,
                    "SELECT to_char(date_trunc('month', now() AT TIME ZONE 'UTC')"
                    + " - interval '6 months', 'YYYY_MM')");
            boolean withinPolicy = remaining.stream()
                    .allMatch(m -> String.valueOf(m.get("partition")).compareTo(
                            "operation_receipt_" + cutoff) >= 0);
            report.put("retention_cutoff", cutoff);
            checks.expect(withinPolicy,
                    "every month still there is inside the retention window, starting at " + cutoff);

            long stillReadable = Fx.scalarLong(ro, "SELECT count(*) FROM poc.operation_receipt");
            report.put("receipts_readable_after_the_sweep", stillReadable);
            checks.expect(stillReadable >= 0, "the table still answers queries after the sweep");
            long auditIntact = Fx.scalarLong(ro, "SELECT count(*) FROM " + AUDIT);
            report.put("history_rows_intact", auditIntact);

            // Rebuild the window so the next run starts from where this one did.
            Object created = Fx.scalar(su,
                    "SELECT poc.ensure_month_partitions('poc.operation_receipt'::regclass,"
                    + " now() - interval '12 months', 25)");
            report.put("months_rebuilt", created);

            report.put("maintenance_limit", "nothing in the database creates next month's partition;"
                    + " a schedule outside it has to, and a month that is never created stops writes"
                    + " for that month rather than losing them");
        }

        ctx.evidenceJson("partition-report.json", report);
    }

    private static final String MONTHLY_ROWS =
            "SELECT substring(c.relname from '[0-9]{4}_[0-9]{2}$') AS month_key,"
            + "   to_char(to_date(right(c.relname, 7), 'YYYY_MM'), 'YYYY-MM-DD') AS month,"
            + "   c.relname AS partition,"
            + "   (SELECT count(*) FROM poc.customer_attr_audit a WHERE a.tableoid = c.oid) AS rows"
            + "  FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid"
            + " WHERE i.inhparent = ?::regclass ORDER BY 1";

    private static final String MONTHS =
            "SELECT c.relname AS partition FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid"
            + " WHERE i.inhparent = ?::regclass ORDER BY 1";

    private void insertProbe(Connection c, Instant at) throws Exception {
        Fx.update(c, "INSERT INTO " + AUDIT
                + " (at, origin, cust_id, old_version, new_version, before_exists, after_exists, patch)"
                + " VALUES (?, 'SEED', ?, 0, 1, false, true, '{}'::jsonb)", at, PROBE_CUSTOMER);
    }

    /** Detaches a partition while another session is reading the table, and times the wait. */
    private Map<String, Object> detachUnderReader(ScenarioContext ctx, Connection su, String partition)
            throws Exception {
        AtomicBoolean reading = new AtomicBoolean(false);
        List<Map<String, Object>> waits = Collections.synchronizedList(new ArrayList<>());
        Thread reader = Thread.ofPlatform().name("partition-reader").start(() -> {
            try (Connection ro = Fx.as(ctx, "ecif_ro")) {
                // The read lock is held for the whole transaction, so the count and the pause have
                // to sit inside one.
                ro.setAutoCommit(false);
                Fx.scalar(ro, "SELECT count(*) FROM " + AUDIT);
                reading.set(true);
                Fx.scalar(ro, "SELECT pg_sleep(2)");
                ro.commit();
            } catch (Exception e) {
                waits.add(Map.of("reader_failed", Fx.message(e)));
            }
        });
        Thread sampler = Thread.ofPlatform().name("partition-lock-sampler").daemon().start(() -> {
            try (Connection monitor = Fx.as(ctx, "ecif_monitor")) {
                for (int i = 0; i < 400; i++) {
                    List<Map<String, Object>> blocked = Fx.rows(monitor,
                            "SELECT pid, wait_event_type, wait_event, left(query, 60) AS query"
                            + "  FROM pg_stat_activity WHERE datname = current_database()"
                            + "    AND wait_event_type = 'Lock'");
                    waits.addAll(blocked);
                    Thread.sleep(10);
                }
            } catch (Exception e) {
                waits.add(Map.of("sampler_stopped", Fx.message(e)));
            }
        });
        while (!reading.get()) {
            Thread.sleep(10);
        }
        Thread.sleep(200);
        Instant started = Instant.now();
        Fx.exec(su, "ALTER TABLE " + AUDIT + " DETACH PARTITION poc." + partition);
        long waitedMs = Duration.between(started, Instant.now()).toMillis();
        reader.join(20_000);
        sampler.interrupt();

        Fx.exec(su, "ALTER TABLE " + AUDIT + " ATTACH PARTITION poc." + partition
                + " FOR VALUES FROM ('" + futureMonth + "') TO ('"
                + futureMonth.plus(31, ChronoUnit.DAYS).atOffset(ZoneOffset.UTC).toLocalDate()
                        .withDayOfMonth(1).atStartOfDay().toInstant(ZoneOffset.UTC) + "')");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("detach_waited_ms", waitedMs);
        out.put("lock_waits_seen", waits.size());
        out.put("sample", waits.stream().limit(5).toList());
        out.put("note", "detaching takes an exclusive lock for a moment, so it queues behind a reader"
                + " already on the table; the concurrent form of the statement cannot be used from"
                + " inside a function, which is why the sweep takes this lock");
        checks.expect(waitedMs >= 0, "detaching a month while a reader holds the table was measured: "
                + waitedMs + " ms");
        return out;
    }

    private static String partitionName(Connection su, String parent, Instant month) throws Exception {
        Fx.scalar(su, "SELECT poc.ensure_month_partitions(?::regclass, ?, 1)", parent, month);
        return Fx.scalarText(su, "SELECT c.relname FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid"
                + " WHERE i.inhparent = ?::regclass"
                + "   AND c.relname = split_part(?, '.', 2) || '_' || to_char(?::timestamptz AT TIME ZONE 'UTC', 'YYYY_MM')",
                parent, parent, month);
    }

    /** How many partitions a plan actually opened. */
    private static int countScans(Object plan) {
        String text = poc.infra.Json.write(plan);
        int count = 0;
        int at = 0;
        while ((at = text.indexOf("\"Relation Name\"", at + 1)) > 0) {
            count++;
        }
        return count;
    }

    @Override
    public void cleanup(ScenarioContext ctx) throws Exception {
        try (Connection su = Fx.as(ctx, "postgres")) {
            Fx.update(su, "DELETE FROM " + AUDIT + " WHERE cust_id = ?", PROBE_CUSTOMER);
            Fx.scalar(su, "SELECT poc.ensure_month_partitions(?::regclass, now() - interval '12 months', 25)", AUDIT);
            Fx.scalar(su, "SELECT poc.ensure_month_partitions('poc.operation_receipt'::regclass,"
                    + " now() - interval '12 months', 25)");
            Fx.scalar(su, "SELECT poc.ensure_month_partitions('poc.webhook_event'::regclass,"
                    + " now() - interval '12 months', 25)");
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
