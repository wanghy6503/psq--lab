package poc.scenario.functional;

import poc.datagen.DatasetSpec;
import poc.datagen.Datasets;
import poc.datagen.Manifest;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * The same seed has to produce the same data whoever generates it and however the work is divided.
 *
 * <p>Two runs are made of one data set: one writer taking the whole thing in large pieces, and four
 * writers taking it in pieces that do not divide evenly into anything. Every table's row count and
 * every table's hash has to match across the two, and so does the identifier of the data set
 * itself. Nothing about scheduling, and nothing about the clock, may reach the data.
 *
 * <p>The size is the one the evaluation runs at. Holding the per-row hashes of a data set that size
 * needs room, so the scenario checks it has that room first and says so rather than failing part
 * way through.
 */
public final class GeneratorReproducibility implements Scenario {

    private static final int SCALE = 100_000;
    private static final long BYTES_PER_ROW = 320;
    private static final long ROWS_PER_CUSTOMER = 11;

    private final Checks checks = new Checks();
    private final Map<String, Object> report = new LinkedHashMap<>();
    private String blocked;
    private Path second;

    @Override
    public void execute(ScenarioContext ctx) throws Exception {
        long needed = (long) SCALE * ROWS_PER_CUSTOMER * BYTES_PER_ROW;
        long available = Runtime.getRuntime().maxMemory();
        report.put("scale_customers", SCALE);
        report.put("heap_needed_mb", needed / (1024 * 1024));
        report.put("heap_available_mb", available / (1024 * 1024));
        if (available < needed) {
            blocked = "generating " + SCALE + " customers needs about " + (needed / (1024 * 1024))
                    + " MB of heap to hold the per-row hashes and this process has "
                    + (available / (1024 * 1024)) + " MB; run the suite with a larger heap";
            ctx.evidenceJson("reproducibility.json", report);
            return;
        }

        DatasetSpec one = DatasetSpec.correlated(20261207L, SCALE).withChunkEntities(25_000);
        DatasetSpec four = DatasetSpec.correlated(20261207L, SCALE).withChunkEntities(3_137);
        report.put("dataset_id_one_writer", one.datasetId());
        report.put("dataset_id_four_writers", four.datasetId());
        checks.expect(one.datasetId().equals(four.datasetId()),
                "the identifier of the data set does not depend on how the work is divided");

        Path firstDir = ctx.home().workDir("datasets/" + one.datasetId());
        second = ctx.home().workDir("scenario/" + ctx.evidenceDir().getFileName() + "-second");

        Instant started = Instant.now();
        Manifest a = Datasets.generate(one, firstDir, 1);
        long oneWriterMs = Duration.between(started, Instant.now()).toMillis();
        started = Instant.now();
        Manifest b = Datasets.generate(four, second, 4);
        long fourWriterMs = Duration.between(started, Instant.now()).toMillis();

        report.put("one_writer_ms", oneWriterMs);
        report.put("four_writers_ms", fourWriterMs);
        report.put("one_writer_chunks", a.chunkCount());
        report.put("four_writers_chunks", b.chunkCount());
        ctx.metric("one_writer_ms", oneWriterMs);
        ctx.metric("four_writers_ms", fourWriterMs);

        checks.expect(a.chunkCount() != b.chunkCount(),
                "the two runs really did cut the work differently: "
                + a.chunkCount() + " pieces against " + b.chunkCount());

        Map<String, Object> perTable = new LinkedHashMap<>();
        boolean identical = true;
        for (Manifest.TableManifest t : a.tables()) {
            Manifest.TableManifest other = b.table(t.table());
            boolean same = t.rowCount() == other.rowCount() && t.rootHash().equals(other.rootHash());
            identical &= same;
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("rows", t.rowCount());
            entry.put("hash", t.rootHash());
            entry.put("rows_from_four_writers", other.rowCount());
            entry.put("hash_from_four_writers", other.rootHash());
            entry.put("identical", same);
            perTable.put(t.table(), entry);
        }
        report.put("tables", perTable);
        checks.safety(identical,
                "every table has the same number of rows and the same hash from both runs");

        // The pieces themselves differ because the work was cut differently, which is the point:
        // the hash of the whole is independent of how it was cut.
        Map<String, Object> chunkHashes = new LinkedHashMap<>();
        Manifest.TableManifest registry = a.table("poc.customer_registry");
        chunkHashes.put("one_writer", registry.chunks().stream()
                .map(c -> Map.of("chunk", c.chunkId(), "rows", c.rowCount(), "checksum", c.checksum()))
                .toList());
        chunkHashes.put("four_writers", b.table("poc.customer_registry").chunks().stream()
                .limit(8)
                .map(c -> Map.of("chunk", c.chunkId(), "rows", c.rowCount(), "checksum", c.checksum()))
                .toList());
        report.put("chunk_checksums", chunkHashes);

        long totalA = a.tables().stream().mapToLong(Manifest.TableManifest::rowCount).sum();
        long totalB = b.tables().stream().mapToLong(Manifest.TableManifest::rowCount).sum();
        report.put("total_rows", totalA);
        checks.expect(totalA == totalB, "both runs produced the same number of rows in total");
        ctx.metric("total_rows", totalA);

        // The manifest has to describe the files well enough to rebuild from.
        boolean complete = a.tables().stream().allMatch(t -> t.rowCount() == 0
                || (!t.chunks().isEmpty() && !t.columns().isEmpty() && !t.primaryKey().isEmpty()
                    && t.chunks().stream().mapToLong(Manifest.ChunkManifest::rowCount).sum() == t.rowCount()));
        report.put("manifest_complete", complete);
        checks.expect(complete,
                "the manifest names the columns, the key and every piece, and the pieces add up");

        ctx.evidenceJson("reproducibility.json", report);
        ctx.evidenceJson("manifest-one-writer.json", a);
    }

    @Override
    public void cleanup(ScenarioContext ctx) throws Exception {
        // One copy is kept as a cache; the duplicate goes.
        if (second != null && Files.exists(second)) {
            try (Stream<Path> walk = Files.walk(second)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (java.io.IOException ignored) {
                        // a file that is already gone needs no attention
                    }
                });
            }
        }
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        if (blocked != null) {
            return Verdict.blocked(blocked);
        }
        return Verdict.of(checks);
    }
}
