package poc.infra;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Thin wrapper over the docker CLI. Talking to the engine through the CLI (rather than the HTTP API)
 * keeps one code path for the local socket and for remote hosts reached through SSH contexts.
 */
public final class Docker {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofMinutes(2);
    private final String context;

    public Docker(String context) {
        this.context = context;
    }

    public static Docker local() {
        return new Docker(null);
    }

    public Docker withContext(String ctx) {
        return ctx == null || ctx.equals(context) ? this : new Docker(ctx);
    }

    private List<String> base() {
        List<String> cmd = new ArrayList<>();
        cmd.add("docker");
        if (context != null) {
            cmd.add("--context");
            cmd.add(context);
        }
        return cmd;
    }

    public Proc.Result run(Duration timeout, List<String> args) {
        List<String> cmd = base();
        cmd.addAll(args);
        return Proc.run(cmd, timeout);
    }

    public Proc.Result run(String... args) {
        return run(DEFAULT_TIMEOUT, Arrays.asList(args));
    }

    public Proc.Result runInput(byte[] stdin, Duration timeout, List<String> args) {
        List<String> cmd = base();
        cmd.addAll(args);
        return Proc.run(cmd, stdin, timeout);
    }

    /** Executes a command inside a running container. */
    public Proc.Result exec(String container, String... command) {
        return exec(container, DEFAULT_TIMEOUT, null, List.of(), command);
    }

    public Proc.Result exec(String container, Duration timeout, byte[] stdin, List<String> env, String... command) {
        List<String> args = new ArrayList<>(List.of("exec"));
        if (stdin != null) {
            args.add("-i");
        }
        for (String e : env) {
            args.add("-e");
            args.add(e);
        }
        args.add(container);
        args.addAll(Arrays.asList(command));
        return runInput(stdin, timeout, args);
    }

    /** Runs psql as the local superuser over the Unix socket of a PostgreSQL node. */
    public Proc.Result psql(String container, String database, String sql) {
        return exec(container, Duration.ofMinutes(5), sql.getBytes(StandardCharsets.UTF_8), List.of(),
                "psql", "-X", "-q", "-v", "ON_ERROR_STOP=1", "-At", "-d", database);
    }

    public Proc.Result compose(Path composeFile, Path envFile, String project, Duration timeout, String... args) {
        List<String> a = new ArrayList<>(List.of("compose", "-p", project, "-f", composeFile.toString(),
                "--env-file", envFile.toString()));
        a.addAll(Arrays.asList(args));
        return run(timeout, a);
    }

    /** State of a container: running, exited, paused, ... or "absent". */
    public String state(String container) {
        Proc.Result r = run("container", "inspect", "-f", "{{.State.Status}}", container);
        return r.ok() ? r.outTrim() : "absent";
    }

    public JsonNode inspect(String object) {
        Proc.Result r = run("inspect", object).check();
        return Json.parse(r.out()).get(0);
    }

    public boolean exists(String kind, String name) {
        return run(kind, "inspect", name).ok();
    }

    public void ensureNetwork(String name) {
        if (!exists("network", name)) {
            run("network", "create", "--driver", "bridge", "--label", "pgpoc=1", name).check();
        }
    }

    public void ensureVolume(String name) {
        if (!exists("volume", name)) {
            run("volume", "create", "--label", "pgpoc=1", name).check();
        }
    }

    /** Attaches the container this CLI runs in to a network, if the CLI runs inside a container. */
    public void attachSelf(String network) {
        String self = selfContainer();
        if (self == null) {
            return;
        }
        JsonNode nets = inspect(self).path("NetworkSettings").path("Networks");
        if (!nets.has(network)) {
            run("network", "connect", network, self).check();
        }
    }

    public void detachSelf(String network) {
        String self = selfContainer();
        if (self != null) {
            run("network", "disconnect", network, self);
        }
    }

    /** Id of the container this JVM runs in, or null when running directly on a host. */
    public String selfContainer() {
        String id = System.getenv("HOSTNAME");
        if (id == null || !java.nio.file.Files.exists(Path.of("/.dockerenv"))) {
            return null;
        }
        return run("container", "inspect", "-f", "{{.Id}}", id).ok() ? id : null;
    }

    /**
     * Replaces the files of a volume with those of a local directory, streaming a tar archive into a
     * short-lived helper container so it also works on remote engines. Directories are kept rather
     * than recreated: containers mount sub-directories of the volume, and such a mount keeps pointing
     * at the original directory even after a directory of the same name is created again.
     */
    public void syncDirToVolume(Path dir, String volume, String helperImage) {
        String docker = String.join(" ", base());
        String script = "tar -C '" + dir + "' -cf - . | " + docker + " run --rm -i -v " + volume
                + ":/dst " + helperImage + " sh -c 'find /dst -mindepth 1 -type f -delete && tar -xf - -C /dst"
                + " && chmod -R a+rX /dst'";
        Proc.run(List.of("sh", "-c", script), Duration.ofMinutes(2)).check();
    }
}
