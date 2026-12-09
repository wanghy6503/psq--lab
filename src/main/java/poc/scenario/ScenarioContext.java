package poc.scenario;

import poc.fault.FaultInjector;
import poc.infra.Cluster;
import poc.infra.Home;
import poc.infra.Json;
import poc.inventory.Inventory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/** Everything a scenario may touch, plus the place where it leaves its evidence. */
public final class ScenarioContext {

    private final Home home;
    private final Cluster cluster;
    private final FaultInjector faults;
    private final Path evidenceDir;
    private final Consumer<String> log;
    private final Map<String, Object> metrics = new LinkedHashMap<>();
    private final Map<String, Object> state = new LinkedHashMap<>();

    public ScenarioContext(Home home, Cluster cluster, FaultInjector faults, Path evidenceDir, Consumer<String> log) {
        this.home = home;
        this.cluster = cluster;
        this.faults = faults;
        this.evidenceDir = evidenceDir;
        this.log = log;
    }

    public Home home() {
        return home;
    }

    public Cluster cluster() {
        return cluster;
    }

    public Inventory inventory() {
        return cluster.inventory();
    }

    public FaultInjector faults() {
        return faults;
    }

    public Path evidenceDir() {
        return evidenceDir;
    }

    public void log(String message) {
        String line = Instant.now() + " " + message;
        log.accept(message);
        try {
            Files.writeString(evidenceDir.resolve("timeline.log"), line + "\n",
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A measured value that goes into result.json. */
    public void metric(String name, Object value) {
        metrics.put(name, value);
    }

    public Map<String, Object> metrics() {
        return metrics;
    }

    /** Scratch values handed from execute() to verify(). */
    @SuppressWarnings("unchecked")
    public <T> T get(String key) {
        return (T) state.get(key);
    }

    public void put(String key, Object value) {
        state.put(key, value);
    }

    public Path evidence(String name, String content) {
        Path p = evidenceDir.resolve(name);
        try {
            Files.writeString(p, content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return p;
    }

    public Path evidenceJson(String name, Object value) {
        Path p = evidenceDir.resolve(name);
        Json.writeFile(p, value);
        return p;
    }

    public String primarySite() {
        return inventory().primarySite();
    }
}
