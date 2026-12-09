package poc.datagen;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/**
 * Writes one chunk of a data set and measures it as it goes.
 *
 * <p>A chunk covers a fixed range of entity ordinals, never a range of time or of work completed,
 * so its boundaries are the same whoever writes it and however many writers there are. Alongside
 * the comma separated text each row's canonical hash is kept with an encoded form of its primary
 * key, which is what lets a table hash be folded later in key order rather than in the order rows
 * happened to arrive.
 */
public final class ChunkWriter implements Generator.RowSink, AutoCloseable {

    /** A row's position in its table, and the hash of its canonical form. */
    public record RowHash(String key, byte[] hash) {
    }

    /** What one chunk produced, per table. */
    public record ChunkResult(int chunkId,
                              Map<String, List<RowHash>> rowHashes,
                              Map<String, Long> rowCounts,
                              Map<String, String> chunkChecksums) {
    }

    /** Separator and terminator for a key part; below every byte the data can contain. */
    private static final char PART_END = '\u0001';

    /** Shifts a signed key part above zero so its fixed width text orders by value. */
    private static final long KEY_OFFSET = 1_000_000_000_000_000_000L;

    private final Path directory;
    private final int chunkId;
    private final Map<String, Writer> writers = new LinkedHashMap<>();
    private final Map<String, List<RowHash>> rowHashes = new LinkedHashMap<>();
    private final Map<String, StringBuilder> chunkDigests = new LinkedHashMap<>();

    public ChunkWriter(Path directory, int chunkId) {
        this.directory = directory;
        this.chunkId = chunkId;
    }

    public static String fileName(Tables.Table table, int chunkId) {
        return table.qualifiedName().replace('.', '_') + "." + String.format("%06d", chunkId) + ".csv.gz";
    }

    @Override
    public void row(Tables.Table table, Object[] values) {
        String name = table.qualifiedName();
        Writer writer = writers.computeIfAbsent(name, n -> open(table));
        try {
            writer.write(csvLine(table, values));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        byte[] hash = Canonical.sha256(Canonical.row(table, values).getBytes(StandardCharsets.UTF_8));
        rowHashes.computeIfAbsent(name, n -> new ArrayList<>()).add(new RowHash(keyOf(table, values), hash));
        chunkDigests.computeIfAbsent(name, n -> new StringBuilder()).append(Canonical.hex(hash));
    }

    public ChunkResult result() {
        Map<String, Long> counts = new LinkedHashMap<>();
        Map<String, String> checksums = new LinkedHashMap<>();
        rowHashes.forEach((name, hashes) -> {
            counts.put(name, (long) hashes.size());
            checksums.put(name, Canonical.sha256Hex(chunkDigests.get(name).toString()));
        });
        return new ChunkResult(chunkId, rowHashes, counts, checksums);
    }

    @Override
    public void close() {
        writers.values().forEach(w -> {
            try {
                w.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    /** Folds row hashes into one table hash, in primary key order. */
    public static String rootHash(List<RowHash> hashes) {
        List<RowHash> ordered = new ArrayList<>(hashes);
        ordered.sort((a, b) -> Canonical.byteOrder().compare(a.key(), b.key()));
        StringBuilder joined = new StringBuilder(ordered.size() * 64);
        ordered.forEach(h -> joined.append(Canonical.hex(h.hash())));
        return Canonical.sha256Hex(joined.toString());
    }

    /**
     * The primary key as one string that sorts the way the database sorts the key columns: numbers
     * and moments at a fixed width so their text order is their value order, text as it stands,
     * each part closed by a terminator that is below anything the data can hold.
     */
    static String keyOf(Tables.Table table, Object[] values) {
        StringBuilder key = new StringBuilder(32);
        for (String column : table.primaryKey()) {
            Object part = values[table.indexOf(column)];
            switch (part) {
                case String s -> key.append(s);
                case Long l -> {
                    if (Math.abs(l) >= KEY_OFFSET) {
                        throw new IllegalStateException("key part " + l + " is too wide to order as text");
                    }
                    key.append(String.format("%020d", l + KEY_OFFSET));
                }
                case Instant t -> key.append(String.format("%020d", t.getEpochSecond() + KEY_OFFSET))
                                     .append(String.format("%09d", t.getNano()));
                case LocalDate d -> key.append(String.format("%020d", d.toEpochDay() + KEY_OFFSET));
                case null -> throw new IllegalStateException(table.qualifiedName() + " has a null key part");
                default -> throw new IllegalStateException("no key form for " + part.getClass());
            }
            key.append(PART_END);
        }
        return key.toString();
    }

    private Writer open(Tables.Table table) {
        try {
            Files.createDirectories(directory);
            Path file = directory.resolve(fileName(table, chunkId));
            return new BufferedWriter(new OutputStreamWriter(
                    new GZIPOutputStream(Files.newOutputStream(file)), StandardCharsets.UTF_8), 1 << 16);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * One row of comma separated text. Text and JSON are always quoted so that an empty string
     * stays an empty string instead of arriving as a missing value.
     */
    static String csvLine(Tables.Table table, Object[] values) {
        StringBuilder line = new StringBuilder(256);
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                line.append(',');
            }
            line.append(csvField(values[i]));
        }
        return line.append('\n').toString();
    }

    static String csvField(Object value) {
        return switch (value) {
            case null -> "";
            case Canonical.Json j -> quote(j.text());
            case String s -> quote(s);
            case Boolean b -> b ? "t" : "f";
            case BigDecimal d -> Canonical.number(d);
            case Number n -> n.toString();
            case Instant t -> quote(Canonical.timestamp(t));
            case LocalDate d -> quote(d.toString());
            default -> throw new IllegalArgumentException("no field form for " + value.getClass());
        };
    }

    private static String quote(String s) {
        return '"' + s.replace("\"", "\"\"") + '"';
    }
}
