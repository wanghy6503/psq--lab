package poc.scenario.functional;

import com.zaxxer.hikari.HikariDataSource;
import poc.datagen.Canonical;
import poc.datagen.DatasetSpec;
import poc.datagen.Manifest;
import poc.db.Db;
import poc.infra.Json;
import poc.scenario.ScenarioContext;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Shared plumbing for the functional scenarios: connections per role, fixture identities that can
 * never collide with generated data, and the small query helpers every scenario needs.
 *
 * <p>Fixture customers are numbered from the top of the identifier space while generated customers
 * are numbered from the bottom, so a scenario can create and delete its own rows without ever
 * touching the loaded data set, and the clean-up below removes exactly those rows.
 */
final class Fx {

    /** Prefix shared by every identifier this package creates. */
    static final String FIXTURE_PERSON_PREFIX = "T9";
    static final String FIXTURE_COMPANY_PREFIX = "T9";
    static final long FIXTURE_ACCOUNT_BASE = 900_000_000_000L;

    private Fx() {
    }

    // ------------------------------------------------------------------ connections

    static List<String> hosts(ScenarioContext ctx) {
        return ctx.inventory().names(ctx.primarySite(), "pg");
    }

    static Connection as(ScenarioContext ctx, String role) throws SQLException {
        Connection c = Db.connect(hosts(ctx), Db.DATABASE, role, "primary");
        c.setAutoCommit(true);
        return c;
    }

    static HikariDataSource pool(ScenarioContext ctx, String role, int size, String name) {
        return Db.pool(hosts(ctx), Db.DATABASE, role, size, name);
    }

    // ------------------------------------------------------------------ identities

    /** A person identifier well above every generated one. */
    static String personId(int n) {
        return "T" + String.format(Locale.ROOT, "%09d", 900_000_000 + n);
    }

    static String companyId(int n) {
        return "T" + String.format(Locale.ROOT, "%07d", 9_000_000 + n);
    }

    static String personCustId(int n) {
        return "P:" + personId(n);
    }

    static String companyCustId(int n) {
        return "C:" + companyId(n);
    }

    /** A version 7 identifier whose embedded timestamp is the given moment. */
    static UUID uuidV7(long epochMillis) {
        byte[] b = new byte[16];
        ThreadLocalRandom.current().nextBytes(b);
        for (int i = 0; i < 6; i++) {
            b[i] = (byte) (epochMillis >>> (8 * (5 - i)));
        }
        b[6] = (byte) ((b[6] & 0x0F) | 0x70);
        b[8] = (byte) ((b[8] & 0x3F) | 0x80);
        long hi = 0;
        long lo = 0;
        for (int i = 0; i < 8; i++) {
            hi = (hi << 8) | (b[i] & 0xFFL);
            lo = (lo << 8) | (b[i + 8] & 0xFFL);
        }
        return new UUID(hi, lo);
    }

    static UUID uuidV7() {
        return uuidV7(System.currentTimeMillis());
    }

    /** A stable hash of the immutable business intent behind a request. */
    static String intentHash(String operation, String custId, String change, String actor) {
        return Canonical.sha256Hex(operation + "|" + custId + "|" + change + "|" + actor);
    }

    // ------------------------------------------------------------------ queries

    interface Sql {
        void run() throws Exception;
    }

    /** Runs a statement and reports either success or the SQLSTATE that refused it. */
    static String attempt(Sql s) {
        try {
            s.run();
            return "OK";
        } catch (Exception e) {
            return state(e) + " " + abbreviate(message(e));
        }
    }

    /** The SQLSTATE of a failure, or the exception class when it did not come from the server. */
    static String state(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException s && s.getSQLState() != null) {
                return s.getSQLState();
            }
        }
        return e.getClass().getSimpleName();
    }

    static String message(Throwable e) {
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    static String abbreviate(String s) {
        String t = s.strip().replace('\n', ' ');
        return t.length() > 200 ? t.substring(0, 200) + "..." : t;
    }

    static long scalarLong(Connection c, String sql, Object... args) throws SQLException {
        Object v = scalar(c, sql, args);
        return v == null ? 0 : ((Number) v).longValue();
    }

    static String scalarText(Connection c, String sql, Object... args) throws SQLException {
        Object v = scalar(c, sql, args);
        return v == null ? null : v.toString();
    }

    static Object scalar(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getObject(1) : null;
            }
        }
    }

    static List<Map<String, Object>> rows(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                List<Map<String, Object>> out = new ArrayList<>();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        Object v = rs.getObject(i);
                        row.put(md.getColumnLabel(i), v instanceof Timestamp t ? t.toInstant().toString() : v);
                    }
                    out.add(row);
                }
                return out;
            }
        }
    }

    static List<String> column(Connection c, String sql, Object... args) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return out;
    }

    static int update(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            return ps.executeUpdate();
        }
    }

    static void exec(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private static void bind(PreparedStatement ps, Object... args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            Object a = args[i];
            if (a instanceof Instant t) {
                ps.setObject(i + 1, java.time.OffsetDateTime.ofInstant(t, java.time.ZoneOffset.UTC));
            } else {
                ps.setObject(i + 1, a);
            }
        }
    }

    /** The plan of a statement, as JSON, without running any data change. */
    static Object explain(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("EXPLAIN (FORMAT JSON, BUFFERS, ANALYZE) " + sql)) {
            bind(ps, args);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return Json.parse(rs.getString(1));
            }
        }
    }

    /** Whether any node of a plan names the given index or node type. */
    static boolean planMentions(Object plan, String needle) {
        return Json.write(plan).contains(needle);
    }

    // ------------------------------------------------------------------ measurement

    static long walBytes(Connection c) throws SQLException {
        return scalarLong(c, "SELECT pg_wal_lsn_diff(pg_current_wal_lsn(), '0/0')");
    }

    /** Update and hot-update counters of one table, after letting the backend report them. */
    static Map<String, Long> tupleStats(Connection c, String table) throws SQLException {
        Map<String, Long> m = new LinkedHashMap<>();
        m.put("n_tup_upd", scalarLong(c,
                "SELECT coalesce(n_tup_upd,0) FROM pg_stat_user_tables WHERE relid = ?::regclass", table));
        m.put("n_tup_hot_upd", scalarLong(c,
                "SELECT coalesce(n_tup_hot_upd,0) FROM pg_stat_user_tables WHERE relid = ?::regclass", table));
        return m;
    }

    /** Statistics are reported at transaction end and at most once a second. */
    static void settleStats(Connection c) throws SQLException {
        scalar(c, "SELECT pg_sleep(1.2)");
    }

    static long bytes(Connection c, String relation) throws SQLException {
        return scalarLong(c, "SELECT pg_total_relation_size(?::regclass)", relation);
    }

    // ------------------------------------------------------------------ data set

    /** The manifest of the data set the database is currently loaded with. */
    static Manifest loadedDataset(ScenarioContext ctx) throws SQLException {
        String datasetId;
        try (Connection c = as(ctx, "ecif_ro")) {
            datasetId = scalarText(c, "SELECT dataset_id FROM poc.dataset_state"
                    + " ORDER BY updated_at DESC LIMIT 1");
        }
        if (datasetId == null) {
            throw new IllegalStateException("no data set is recorded as loaded");
        }
        return readManifest(datasetDir(ctx, datasetId));
    }

    static Path datasetDir(ScenarioContext ctx, String datasetId) {
        return ctx.home().workDir("datasets/" + datasetId);
    }

    static Manifest readManifest(Path dir) {
        try {
            return Json.MAPPER.readValue(Files.readString(dir.resolve("manifest.json")), Manifest.class);
        } catch (IOException e) {
            throw new UncheckedIOException("no readable manifest under " + dir, e);
        }
    }

    /** Rebuilds the specification a manifest was produced from, so the generator can be replayed. */
    static DatasetSpec specOf(Manifest m) {
        return new DatasetSpec(m.seed(), m.scaleCustomers(), m.profile(), Instant.parse(m.baseTime()),
                m.generatorVersion(), m.chunkEntities(), m.comparisonModels());
    }

    // ------------------------------------------------------------------ fixtures

    /** Creates the base row and the registry entry a fixture customer needs. */
    static void createPerson(Connection loader, int n) throws SQLException {
        String pid = personId(n);
        update(loader, "INSERT INTO ecif.db_cifpsn_dds (db_cifpsn_pidno, db_cifpsn_name)"
                + " VALUES (?, ?) ON CONFLICT DO NOTHING", pid, "fixture " + n);
        update(loader, "INSERT INTO poc.customer_registry (cust_id, cust_kind, person_id, attr_version)"
                + " VALUES (?, 'P', ?, 0) ON CONFLICT DO NOTHING", personCustId(n), pid);
    }

    static void createCompany(Connection loader, int n) throws SQLException {
        String cid = companyId(n);
        update(loader, "INSERT INTO ecif.db_cifcmp_dds (db_cifcmp_entpno, db_cifcmp_cname)"
                + " VALUES (?, ?) ON CONFLICT DO NOTHING", cid, "fixture " + n);
        update(loader, "INSERT INTO poc.customer_registry (cust_id, cust_kind, company_id, attr_version)"
                + " VALUES (?, 'C', ?, 0) ON CONFLICT DO NOTHING", companyCustId(n), cid);
    }

    /**
     * Removes every row this package may have created, in foreign key order. Scenarios call it in
     * both prepare and cleanup so a run that was interrupted cannot leave anything behind that a
     * later full-table comparison would count.
     */
    static void removeFixtures(Connection loader) throws SQLException {
        String custMatch = " WHERE cust_id LIKE 'P:T9%' OR cust_id LIKE 'C:T9%'";
        update(loader, "DELETE FROM poc.webhook_event" + custMatch);
        update(loader, "DELETE FROM poc.operation_receipt" + custMatch);
        update(loader, "DELETE FROM poc.customer_attr_audit" + custMatch);
        update(loader, "DELETE FROM model_cmp.cust_attr_value" + custMatch);
        update(loader, "DELETE FROM model_cmp.cust_attr_envelope" + custMatch);
        update(loader, "DELETE FROM ecif.ecif_cust_attr" + custMatch);
        update(loader, "DELETE FROM poc.account_owner WHERE account_no >= " + FIXTURE_ACCOUNT_BASE);
        update(loader, "DELETE FROM poc.customer_registry" + custMatch);
        update(loader, "DELETE FROM ecif.db_actpsn_dds WHERE db_actpsn_actno >= " + FIXTURE_ACCOUNT_BASE);
        update(loader, "DELETE FROM ecif.db_actcmp_dds WHERE db_actcmp_actno >= " + FIXTURE_ACCOUNT_BASE);
        update(loader, "DELETE FROM ecif.db_cifpsn_dds WHERE db_cifpsn_pidno LIKE 'T9%'");
        update(loader, "DELETE FROM ecif.db_cifcmp_dds WHERE db_cifcmp_entpno LIKE 'T9%'");
        update(loader, "DELETE FROM compat.db_cifpsn_dds WHERE db_cifpsn_pidno LIKE 'T9%'");
        update(loader, "DELETE FROM poc.attribute_definition_history WHERE atrno LIKE 'Z%'");
        update(loader, "DELETE FROM poc.attribute_definition_audit WHERE atrno LIKE 'Z%'");
        update(loader, "DELETE FROM poc.index_registry WHERE atrno LIKE 'Z%'");
        update(loader, "DELETE FROM ecif.ecif_camr_json WHERE atrno LIKE 'Z%'");
        update(loader, "DELETE FROM ecif.ecif_camr_meta WHERE atrno LIKE 'Z%'");
        update(loader, "DELETE FROM compat.db_camr_dds WHERE db_camr_atrno LIKE 'Z%'");
        update(loader, "DELETE FROM poc.import_reject WHERE run_id LIKE 'scenario-%'");
    }

    // ------------------------------------------------------------------ documents

    /** The first definition of a value type that a customer of this kind may carry. */
    static poc.datagen.Definitions.Definition definition(char kind, poc.datagen.Definitions.ValueType type,
                                                         boolean withOptions, boolean nullable) {
        return poc.datagen.Definitions.all().stream()
                .filter(d -> d.valueType() == type && d.appliesTo(kind)
                        && d.hasOptions() == withOptions && d.nullable() == nullable)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "the dictionary has no " + type + " attribute for customer kind " + kind));
    }

    /** A value that satisfies the definition, written the way the document stores it. */
    static String sampleValue(poc.datagen.Definitions.Definition d) {
        return switch (d.valueType()) {
            case STRING -> d.hasOptions() ? "\"" + d.options().getFirst() + "\"" : "\"alpha1\"";
            case NUMBER -> "123.45";
            case BOOLEAN -> "true";
            case DATE -> "\"2026-01-15\"";
            case ARRAY -> "[\"alpha\",\"bravo\"]";
            case OBJECT -> "{\"channels\":[\"APP\"],\"consent\":true}";
        };
    }

    /** One attribute of every value type a customer of this kind may carry. */
    static Map<String, String> sampleDocument(char kind) {
        Map<String, String> out = new LinkedHashMap<>();
        for (poc.datagen.Definitions.ValueType type : poc.datagen.Definitions.ValueType.values()) {
            poc.datagen.Definitions.Definition d = definition(kind, type,
                    type == poc.datagen.Definitions.ValueType.STRING, false);
            out.put(d.atrno(), sampleValue(d));
        }
        return out;
    }

    /** Assembles attribute values into the document text the interface accepts. */
    static String document(Map<String, String> valuesByCode) {
        StringBuilder b = new StringBuilder("{");
        valuesByCode.forEach((code, value) -> {
            if (b.length() > 1) {
                b.append(',');
            }
            b.append('"').append(code).append("\":").append(value);
        });
        return b.append('}').toString();
    }

    // ------------------------------------------------------------------ files

    /** Runs a project SQL file as one statement batch; used for the index profile scripts. */
    static void runSqlFile(Connection superuser, Path file) throws SQLException {
        String sql;
        try {
            sql = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
        exec(superuser, sql);
    }

    static Path profile(ScenarioContext ctx, String name) {
        return ctx.home().project("db/profiles/" + name);
    }

    /**
     * Reads a comma separated file with a header row. Quoted fields may contain commas, newlines
     * and doubled quotes, which the mapping catalogue uses for its notes.
     */
    static List<Map<String, String>> readCsv(Path file) {
        String text;
        try {
            text = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
        if (!text.isEmpty() && text.charAt(0) == '﻿') {
            text = text.substring(1);
        }
        List<List<String>> records = new ArrayList<>();
        List<String> record = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    field.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                record.add(field.toString());
                field.setLength(0);
            } else if (c == '\n') {
                record.add(field.toString());
                field.setLength(0);
                records.add(record);
                record = new ArrayList<>();
            } else if (c != '\r') {
                field.append(c);
            }
        }
        if (field.length() > 0 || !record.isEmpty()) {
            record.add(field.toString());
            records.add(record);
        }
        List<String> header = records.getFirst();
        List<Map<String, String>> out = new ArrayList<>(records.size() - 1);
        for (int r = 1; r < records.size(); r++) {
            List<String> values = records.get(r);
            if (values.size() == 1 && values.getFirst().isBlank()) {
                continue;
            }
            Map<String, String> row = new LinkedHashMap<>();
            for (int i = 0; i < header.size(); i++) {
                row.put(header.get(i), i < values.size() ? values.get(i) : "");
            }
            out.add(row);
        }
        return out;
    }

    static String sha256File(Path file) {
        try {
            return Canonical.sha256Hex(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return "unavailable: " + e.getMessage();
        }
    }
}
