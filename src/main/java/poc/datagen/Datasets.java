package poc.datagen;

import com.fasterxml.jackson.core.type.TypeReference;
import org.postgresql.PGConnection;
import org.postgresql.copy.CopyManager;
import poc.infra.Json;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;

/**
 * The entry point for producing, loading and checking an evaluation data set.
 *
 * <p>Three steps, each able to run on its own: generate writes the data and a manifest describing
 * it, load streams that data into a database, and verify asks the database to recompute what the
 * manifest claims. The manifest is written from the generated values and the check is computed from
 * the stored ones, so the two sides can disagree, which is the point.
 *
 * <pre>{@code
 * DatasetSpec spec = DatasetSpec.correlated(20261207L, 100_000);
 * Path out = Path.of("out/datasets", spec.datasetId());
 * Manifest manifest = Datasets.generate(spec, out, 4);
 * Datasets.LoadResult loaded = Datasets.load(spec, out, dataSource, 4);
 * VerifyResult verified = Datasets.verify(spec, out, dataSource);
 * }</pre>
 */
public final class Datasets {

    /** What a load did, and what it found had already been done. */
    public record LoadResult(String datasetId,
                             int loadGeneration,
                             long chunksCopied,
                             long chunksAlreadyLoaded,
                             long rowsCopied,
                             long durationMillis,
                             List<String> tables) {
    }

    public static final String MANIFEST_FILE = "manifest.json";

    private Datasets() {
    }

    // ------------------------------------------------------------------ generate

    /**
     * Writes the data set and its manifest under {@code outputDir}. Workers divide the chunks
     * between them; because a chunk is a fixed range of ordinals, the files and every hash in the
     * manifest are the same whatever number of workers is used.
     */
    public static Manifest generate(DatasetSpec spec, Path outputDir, int workers) {
        int chunkCount = (spec.scaleCustomers() + spec.chunkEntities() - 1) / spec.chunkEntities();
        List<ChunkWriter.ChunkResult> results = inParallel(workers, chunkTasks(spec, outputDir, chunkCount));

        Map<String, List<ChunkWriter.RowHash>> hashes = new LinkedHashMap<>();
        Map<String, List<Manifest.ChunkManifest>> chunks = new LinkedHashMap<>();
        for (ChunkWriter.ChunkResult r : results) {
            r.rowHashes().forEach((table, rows) ->
                    hashes.computeIfAbsent(table, t -> new ArrayList<>()).addAll(rows));
            r.rowCounts().forEach((table, count) ->
                    chunks.computeIfAbsent(table, t -> new ArrayList<>()).add(new Manifest.ChunkManifest(
                            r.chunkId(), fileNameOf(table, r.chunkId()), count, r.chunkChecksums().get(table))));
        }

        List<Manifest.TableManifest> tables = new ArrayList<>();
        for (Tables.Table table : allTables(spec)) {
            List<ChunkWriter.RowHash> rows = hashes.getOrDefault(table.qualifiedName(), List.of());
            List<Manifest.ChunkManifest> tableChunks =
                    new ArrayList<>(chunks.getOrDefault(table.qualifiedName(), List.of()));
            tableChunks.sort((a, b) -> Integer.compare(a.chunkId(), b.chunkId()));
            tables.add(new Manifest.TableManifest(table.qualifiedName(),
                    table.columns().stream().map(Tables.Column::name).toList(),
                    table.primaryKey(), rows.size(), ChunkWriter.rootHash(rows), tableChunks));
        }

        Manifest manifest = new Manifest(Manifest.SCHEMA_VERSION, spec.datasetId(),
                spec.generatorVersion(), spec.seed(), spec.scaleCustomers(), spec.profile(),
                spec.baseTime().toString(), Definitions.dictionaryHash(), spec.comparisonModels(),
                spec.chunkEntities(), chunkCount, tables);
        write(outputDir.resolve(MANIFEST_FILE), Json.write(manifest));
        return manifest;
    }

    private static List<Callable<ChunkWriter.ChunkResult>> chunkTasks(DatasetSpec spec, Path dir, int chunkCount) {
        List<Callable<ChunkWriter.ChunkResult>> tasks = new ArrayList<>(chunkCount);
        for (int chunk = 0; chunk < chunkCount; chunk++) {
            int id = chunk;
            tasks.add(() -> {
                Generator generator = new Generator(spec);
                try (ChunkWriter writer = new ChunkWriter(dir, id)) {
                    if (id == 0) {
                        generator.fixedRows(writer);
                    }
                    long from = (long) id * spec.chunkEntities();
                    long to = Math.min(from + spec.chunkEntities(), spec.scaleCustomers());
                    for (long ordinal = from; ordinal < to; ordinal++) {
                        generator.customer(ordinal, writer);
                    }
                    return writer.result();
                }
            });
        }
        return tasks;
    }

    // ------------------------------------------------------------------ load

    /**
     * Streams the generated files into the database with the copy protocol, one transaction per
     * chunk. A chunk whose receipt is already present with the same checksum and row count is left
     * alone, so an interrupted load can simply be run again. Tables are loaded in dependency order;
     * chunks within a table go in parallel.
     *
     * <p>A load resumes the generation it was already using. Rebuilding the same data set from
     * empty tables is a different thing and has to say so: remove this data set's rows from
     * poc.load_chunk and poc.dataset_state first, and the next load starts a fresh generation
     * rather than deciding, from receipts alone, that there is nothing left to do.
     */
    public static LoadResult load(DatasetSpec spec, Path outputDir, DataSource dataSource, int workers) {
        Manifest manifest = readManifest(outputDir);
        long started = System.nanoTime();
        int loadGeneration = loadGeneration(dataSource, manifest.datasetId());
        recordState(dataSource, manifest, loadGeneration, "LOADING");
        long copied = 0;
        long skipped = 0;
        long rows = 0;
        List<String> loadedTables = new ArrayList<>();

        for (Tables.Table table : allTables(spec)) {
            Manifest.TableManifest tm = manifest.table(table.qualifiedName());
            if (tm.rowCount() == 0) {
                continue;
            }
            List<Callable<long[]>> tasks = new ArrayList<>();
            for (Manifest.ChunkManifest chunk : tm.chunks()) {
                tasks.add(() -> copyChunk(dataSource, outputDir, table, tm, chunk,
                        manifest.datasetId(), loadGeneration));
            }
            for (long[] outcome : inParallel(workers, tasks)) {
                copied += outcome[0];
                skipped += outcome[1];
                rows += outcome[2];
            }
            loadedTables.add(table.qualifiedName());
            if (hasIdentity(table)) {
                alignIdentity(dataSource, table);
            }
        }

        recordState(dataSource, manifest, loadGeneration, "VERIFIED");
        return new LoadResult(manifest.datasetId(), loadGeneration, copied, skipped, rows,
                (System.nanoTime() - started) / 1_000_000L, loadedTables);
    }

    private static long[] copyChunk(DataSource dataSource, Path dir, Tables.Table table,
                                    Manifest.TableManifest tm, Manifest.ChunkManifest chunk,
                                    String datasetId, int loadGeneration) throws SQLException, IOException {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try {
                if (chunkAlreadyLoaded(c, datasetId, loadGeneration, table, chunk)) {
                    c.rollback();
                    return new long[]{0, 1, 0};
                }
                String columns = tm.columns().stream()
                        .map(Datasets::quoteIdentifier).collect(Collectors.joining(", "));
                String statement = "COPY " + table.qualifiedName() + " (" + columns
                        + ") FROM STDIN WITH (FORMAT csv)";
                CopyManager copy = c.unwrap(PGConnection.class).getCopyAPI();
                long rows;
                try (InputStream in = new GZIPInputStream(
                        Files.newInputStream(dir.resolve(chunk.file())), 1 << 16)) {
                    rows = copy.copyIn(statement, in, 1 << 16);
                }
                if (rows != chunk.rowCount()) {
                    throw new IllegalStateException(table.qualifiedName() + " chunk " + chunk.chunkId()
                            + " copied " + rows + " rows but the manifest claims " + chunk.rowCount());
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO poc.load_chunk"
                        + " (dataset_id, load_generation, table_name, chunk_id, checksum, row_count)"
                        + " VALUES (?, ?, ?, ?, ?, ?)")) {
                    ps.setString(1, datasetId);
                    ps.setInt(2, loadGeneration);
                    ps.setString(3, table.qualifiedName());
                    ps.setInt(4, chunk.chunkId());
                    ps.setString(5, chunk.checksum());
                    ps.setLong(6, rows);
                    ps.executeUpdate();
                }
                c.commit();
                return new long[]{1, 0, rows};
            } catch (RuntimeException | SQLException | IOException e) {
                c.rollback();
                throw e;
            }
        }
    }

    private static boolean chunkAlreadyLoaded(Connection c, String datasetId, int loadGeneration,
                                              Tables.Table table, Manifest.ChunkManifest chunk)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT checksum, row_count FROM poc.load_chunk"
                + " WHERE dataset_id = ? AND load_generation = ? AND table_name = ? AND chunk_id = ?"
                + " FOR UPDATE")) {
            ps.setString(1, datasetId);
            ps.setInt(2, loadGeneration);
            ps.setString(3, table.qualifiedName());
            ps.setInt(4, chunk.chunkId());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return false;
                }
                if (!chunk.checksum().equals(rs.getString(1)) || rs.getLong(2) != chunk.rowCount()) {
                    throw new IllegalStateException(table.qualifiedName() + " chunk " + chunk.chunkId()
                            + " was already loaded with different contents");
                }
                return true;
            }
        }
    }

    // ------------------------------------------------------------------ verify

    /**
     * Compares the loaded database against the manifest: the number of rows in each table and the
     * table's semantic hash, which the database recomputes from what it stores.
     */
    public static VerifyResult verify(DatasetSpec spec, Path outputDir, DataSource dataSource) {
        Manifest manifest = readManifest(outputDir);
        List<VerifyResult.TableCheck> checks = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        try (Connection c = dataSource.getConnection()) {
            for (Tables.Table table : allTables(spec)) {
                Manifest.TableManifest tm = manifest.table(table.qualifiedName());
                long actualRows = scalarLong(c, "SELECT count(*) FROM " + table.qualifiedName());
                String actualHash = scalarText(c, "SELECT poc.table_root_hash(?::regclass)",
                        table.qualifiedName());
                VerifyResult.TableCheck check = new VerifyResult.TableCheck(
                        table.qualifiedName(), tm.rowCount(), actualRows, tm.rootHash(), actualHash);
                checks.add(check);
                if (!check.rowsMatch()) {
                    problems.add(table.qualifiedName() + " holds " + actualRows
                            + " rows, the manifest claims " + tm.rowCount());
                }
                if (!check.hashMatches()) {
                    problems.add(table.qualifiedName() + " hashes to " + actualHash
                            + ", the manifest claims " + tm.rootHash());
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("verification could not read the database", e);
        }
        return new VerifyResult(manifest.datasetId(), problems.isEmpty(), checks, problems);
    }

    // ------------------------------------------------------------------ shared

    public static Manifest readManifest(Path outputDir) {
        try {
            return Json.MAPPER.readValue(Files.readString(outputDir.resolve(MANIFEST_FILE)),
                    new TypeReference<Manifest>() { });
        } catch (IOException e) {
            throw new UncheckedIOException("no readable manifest under " + outputDir, e);
        }
    }

    static List<Tables.Table> allTables(DatasetSpec spec) {
        if (!spec.comparisonModels()) {
            return Tables.LOAD_ORDER;
        }
        List<Tables.Table> all = new ArrayList<>(Tables.LOAD_ORDER);
        all.addAll(Tables.COMPARISON_ORDER);
        return all;
    }

    private static String fileNameOf(String qualifiedName, int chunkId) {
        return qualifiedName.replace('.', '_') + "." + String.format("%06d", chunkId) + ".csv.gz";
    }

    private static boolean hasIdentity(Tables.Table table) {
        return table.qualifiedName().equals(Tables.CUSTOMER_ATTR_AUDIT.qualifiedName());
    }

    /**
     * Moves the identity sequence past the highest value the load inserted, so the first row a
     * running system writes does not collide with a seeded one.
     */
    private static void alignIdentity(DataSource dataSource, Tables.Table table) {
        String column = table.columns().getFirst().name();
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.execute("SELECT setval(pg_get_serial_sequence('" + table.qualifiedName() + "', '"
                    + column + "'), coalesce((SELECT max(" + column + ") FROM "
                    + table.qualifiedName() + "), 0) + 1, false)");
        } catch (SQLException e) {
            throw new IllegalStateException("could not align the identity of " + table.qualifiedName(), e);
        }
    }

    /** The generation this data set is already being loaded under, or the first one. */
    private static int loadGeneration(DataSource dataSource, String datasetId) {
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT coalesce(max(load_generation), 0) FROM poc.dataset_state WHERE dataset_id = ?")) {
            ps.setString(1, datasetId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("could not choose a load generation", e);
        }
    }

    private static void recordState(DataSource dataSource, Manifest manifest, int loadGeneration,
                                    String readiness) {
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO poc.dataset_state"
                     + " (dataset_id, load_generation, manifest_hash, schema_hash, readiness)"
                     + " VALUES (?, ?, ?, ?, ?)"
                     + " ON CONFLICT (dataset_id, load_generation)"
                     + " DO UPDATE SET readiness = excluded.readiness, updated_at = clock_timestamp()")) {
            ps.setString(1, manifest.datasetId());
            ps.setInt(2, loadGeneration);
            ps.setString(3, Canonical.sha256Hex(Json.write(manifest)));
            ps.setString(4, manifest.dictionaryHash());
            ps.setString(5, readiness);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("could not record the state of the data set", e);
        }
    }

    private static long scalarLong(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static String scalarText(Connection c, String sql, String argument) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, argument);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    private static String quoteIdentifier(String name) {
        return '"' + name.replace("\"", "\"\"") + '"';
    }

    private static void write(Path file, String content) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static <T> List<T> inParallel(int workers, List<Callable<T>> tasks) {
        if (workers <= 1) {
            List<T> out = new ArrayList<>(tasks.size());
            for (Callable<T> task : tasks) {
                out.add(call(task));
            }
            return out;
        }
        try (ExecutorService pool = Executors.newFixedThreadPool(workers)) {
            List<Future<T>> futures = new ArrayList<>(tasks.size());
            tasks.forEach(task -> futures.add(pool.submit(task)));
            List<T> out = new ArrayList<>(tasks.size());
            for (Future<T> future : futures) {
                try {
                    out.add(future.get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted while working", e);
                } catch (ExecutionException e) {
                    throw e.getCause() instanceof RuntimeException r
                            ? r : new IllegalStateException(e.getCause());
                }
            }
            return Collections.unmodifiableList(out);
        }
    }

    private static <T> T call(Callable<T> task) {
        try {
            return task.call();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
