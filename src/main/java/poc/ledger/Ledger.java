package poc.ledger;

import poc.infra.Json;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Client-side, append-only record of every write the harness attempts. The intent is forced to
 * disk before the request is sent and the outcome after the reply arrives, so after any crash the
 * ledger proves which writes the database acknowledged. A write is "lost" when the ledger holds an
 * ACK for it but the database does not contain it.
 */
public final class Ledger implements AutoCloseable {

    public enum Outcome { ACK, ERROR, UNKNOWN }

    private final Path file;
    private final FileChannel channel;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition flushedCond = lock.newCondition();
    private final Condition workCond = lock.newCondition();
    private final Thread flusher;
    private StringBuilder pending = new StringBuilder();
    private long seq;
    private long flushedSeq;
    private boolean closed;
    private IOException failure;

    /**
     * Records are made durable by one background thread in groups: every caller waits until a
     * forced write covers its own record, so the guarantee is the same as a forced write per record
     * while a single fsync serves every record that arrived in the meantime.
     */
    public Ledger(Path file) {
        this.file = file;
        try {
            Files.createDirectories(file.getParent());
            this.channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.flusher = Thread.ofPlatform().name("ledger-flusher").daemon().start(this::flushLoop);
    }

    private void flushLoop() {
        while (true) {
            String batch;
            long upTo;
            lock.lock();
            try {
                while (pending.isEmpty() && !closed) {
                    workCond.awaitUninterruptibly();
                }
                if (pending.isEmpty()) {
                    return;
                }
                batch = pending.toString();
                pending = new StringBuilder();
                upTo = seq;
            } finally {
                lock.unlock();
            }
            IOException err = null;
            try {
                ByteBuffer buf = ByteBuffer.wrap(batch.getBytes(StandardCharsets.UTF_8));
                while (buf.hasRemaining()) {
                    channel.write(buf);
                }
                channel.force(false);
            } catch (IOException e) {
                err = e;
            }
            lock.lock();
            try {
                if (err != null) {
                    failure = err;
                } else {
                    flushedSeq = upTo;
                }
                flushedCond.signalAll();
                if (err != null) {
                    return;
                }
            } finally {
                lock.unlock();
            }
        }
    }

    public Path file() {
        return file;
    }

    public void intent(String opId, Map<String, Object> payload) {
        Map<String, Object> rec = new LinkedHashMap<>();
        rec.put("type", "INTENT");
        rec.put("op", opId);
        rec.putAll(payload);
        append(rec);
    }

    public void outcome(String opId, Outcome outcome, String detail) {
        Map<String, Object> rec = new LinkedHashMap<>();
        rec.put("type", outcome.name());
        rec.put("op", opId);
        if (detail != null) {
            rec.put("detail", detail);
        }
        append(rec);
    }

    /** Appends one record and returns only once it is on stable storage. */
    private void append(Map<String, Object> rec) {
        lock.lock();
        try {
            if (closed) {
                throw new IllegalStateException("ledger closed");
            }
            long mine = ++seq;
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("seq", mine);
            line.put("ts", Instant.now().toString());
            line.putAll(rec);
            pending.append(Json.compact(line)).append('\n');
            workCond.signal();
            while (flushedSeq < mine && failure == null) {
                flushedCond.awaitUninterruptibly();
            }
            if (flushedSeq < mine) {
                throw new UncheckedIOException("ledger write failed", failure);
            }
        } finally {
            lock.unlock();
        }
    }

    /** Flushes outstanding records, closes the ledger and writes its SHA-256 next to it. */
    @Override
    public void close() {
        lock.lock();
        try {
            closed = true;
            workCond.signal();
        } finally {
            lock.unlock();
        }
        try {
            flusher.join();
            channel.force(true);
            channel.close();
            Files.writeString(file.resolveSibling(file.getFileName() + ".sha256"), sha256(file) + "  " + file.getFileName() + "\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while closing the ledger", e);
        }
    }

    public static String sha256(Path f) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(Files.readAllBytes(f)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Operation ids grouped by their final recorded state. */
    public record Summary(Set<String> intents, Set<String> acked, Set<String> errors, Set<String> unknown) {
        public Set<String> pending() {
            Set<String> s = new HashSet<>(intents);
            s.removeAll(acked);
            s.removeAll(errors);
            s.removeAll(unknown);
            return s;
        }
    }

    public static Summary read(Path f) {
        Set<String> intents = new HashSet<>();
        Set<String> acked = new HashSet<>();
        Set<String> errors = new HashSet<>();
        Set<String> unknown = new HashSet<>();
        try {
            List<String> lines = Files.readAllLines(f);
            for (String l : lines) {
                if (l.isBlank()) {
                    continue;
                }
                var n = Json.parse(l);
                String op = n.path("op").asText();
                switch (n.path("type").asText()) {
                    case "INTENT" -> intents.add(op);
                    case "ACK" -> acked.add(op);
                    case "ERROR" -> errors.add(op);
                    case "UNKNOWN" -> unknown.add(op);
                    default -> throw new IllegalStateException("unexpected ledger record " + l);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new Summary(intents, acked, errors, unknown);
    }
}
