package poc.infra;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Runs an external command and captures its exit code and output. */
public final class Proc {

    public record Result(List<String> command, int exit, String out, String err, long millis) {
        public boolean ok() {
            return exit == 0;
        }

        /** Returns this result, or throws with the captured output when the command failed. */
        public Result check() {
            if (exit != 0) {
                throw new ProcException(this);
            }
            return this;
        }

        public String outTrim() {
            return out.strip();
        }
    }

    public static final class ProcException extends RuntimeException {
        private final transient Result result;

        ProcException(Result r) {
            super("command failed (exit " + r.exit() + "): " + String.join(" ", redact(r.command()))
                    + "\n" + tail(r.err().isBlank() ? r.out() : r.err()));
            this.result = r;
        }

        public Result result() {
            return result;
        }
    }

    private Proc() {
    }

    public static Result run(List<String> command, Duration timeout) {
        return run(command, null, timeout);
    }

    /** Runs the command, writing {@code stdin} (if not null) to its standard input. */
    public static Result run(List<String> command, byte[] stdin, Duration timeout) {
        long t0 = System.nanoTime();
        ProcessBuilder pb = new ProcessBuilder(command);
        try {
            Process p = pb.start();
            CompletableFuture<byte[]> out = drain(p.getInputStream());
            CompletableFuture<byte[]> err = drain(p.getErrorStream());
            try (OutputStream os = p.getOutputStream()) {
                if (stdin != null) {
                    os.write(stdin);
                }
            }
            if (!p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
                p.waitFor(5, TimeUnit.SECONDS);
                return new Result(command, 124, str(out.getNow(new byte[0])),
                        "timed out after " + timeout.toSeconds() + "s", ms(t0));
            }
            return new Result(command, p.exitValue(), str(out.join()), str(err.join()), ms(t0));
        } catch (IOException e) {
            return new Result(command, 127, "", e.toString(), ms(t0));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(command, 130, "", "interrupted", ms(t0));
        }
    }

    private static CompletableFuture<byte[]> drain(InputStream in) {
        return CompletableFuture.supplyAsync(() -> {
            try (in; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                in.transferTo(bos);
                return bos.toByteArray();
            } catch (IOException e) {
                return new byte[0];
            }
        });
    }

    private static String str(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }

    private static long ms(long t0) {
        return (System.nanoTime() - t0) / 1_000_000;
    }

    static String tail(String s) {
        String t = s.strip();
        return t.length() > 2000 ? "..." + t.substring(t.length() - 2000) : t;
    }

    /** Hides values of environment assignments so credentials never reach logs. */
    static List<String> redact(List<String> cmd) {
        return cmd.stream()
                .map(a -> a.matches("(?i)[A-Z0-9_]*(PASS|PASSWORD|SECRET|TOKEN)[A-Z0-9_]*=.*")
                        ? a.substring(0, a.indexOf('=') + 1) + "***" : a)
                .toList();
    }
}
