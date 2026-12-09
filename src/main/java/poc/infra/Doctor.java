package poc.infra;

import poc.inventory.Inventory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pre-flight checks of the tool chain, engine resources and the kernel features that some
 * scenarios depend on. Capabilities that are missing do not fail the doctor; they make the
 * dependent scenarios BLOCKED instead.
 */
public final class Doctor {

    public record Check(String name, String status, String detail) {
    }

    private final Docker docker;
    private final Inventory inv;
    private final List<Check> checks = new ArrayList<>();

    public Doctor(Docker docker, Inventory inv) {
        this.docker = docker;
        this.inv = inv;
    }

    public Map<String, Object> run() {
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("timestamp", Instant.now().toString());
        facts.put("inventory", inv.name());

        Proc.Result v = docker.run("version", "--format", "{{.Client.Version}} / {{.Server.Version}}");
        add("docker", v.ok(), v.ok() ? v.outTrim() : v.err().strip());
        if (!v.ok()) {
            facts.put("checks", checks);
            return facts;
        }
        Proc.Result cv = docker.run("compose", "version", "--short");
        add("docker compose", cv.ok(), cv.outTrim());
        Proc.Result bx = docker.run("buildx", "version");
        add("docker buildx", bx.ok(), bx.outTrim());

        Proc.Result info = docker.run("info", "--format", "{{.NCPU}} {{.MemTotal}} {{.KernelVersion}} {{.OperatingSystem}}");
        String[] parts = info.outTrim().split(" ", 4);
        facts.put("engine_cpus", parts[0]);
        facts.put("engine_memory_mb", Long.parseLong(parts[1]) / 1024 / 1024);
        facts.put("kernel", parts.length > 2 ? parts[2] : "");
        facts.put("engine_os", parts.length > 3 ? parts[3] : "");

        boolean tools = docker.exists("image", Images.TOOLS);
        add("tools image", tools, tools ? Images.TOOLS : "missing; run `poc images build`");
        if (tools) {
            long availMb = memAvailableMb();
            facts.put("engine_mem_available_mb", availMb);
            long ours = docker.run("ps", "-q", "--filter", "label=pgpoc.kind")
                    .outTrim().lines().filter(l -> !l.isBlank()).count();
            boolean enough = availMb >= inv.minFreeMemoryMb();
            checks.add(new Check("engine free memory", enough ? "PASS" : (ours > 0 ? "WARN" : "FAIL"),
                    availMb + " MB available, inventory needs " + inv.minFreeMemoryMb() + " MB"
                            + (ours > 0 ? " (" + ours + " deployment containers already running)" : "")));
            Proc.Result df = toolRun(List.of(), "df", "-Pm", "/");
            facts.put("engine_disk", df.outTrim());
            capability("netem", List.of("--cap-add", "NET_ADMIN"), "tc qdisc add dev eth0 root netem delay 5ms && tc qdisc show dev eth0");
            capability("iptables", List.of("--cap-add", "NET_ADMIN"), "iptables -A OUTPUT -d 192.0.2.1 -j DROP && iptables -S OUTPUT");
            capability("watchdog", List.of("--privileged"), "ls -l /dev/watchdog*");
        }
        List<String> missing = new ArrayList<>();
        for (String img : List.of(Images.pgNode(inv.track()), Images.REPO, Images.TOOLS)) {
            if (!docker.exists("image", img)) {
                missing.add(img);
            }
        }
        add("deployment images", missing.isEmpty(), missing.isEmpty() ? "present" : "missing " + missing);
        facts.put("self_container", docker.selfContainer());
        facts.put("checks", checks);
        return facts;
    }

    public boolean passed() {
        return checks.stream().noneMatch(c -> c.status().equals("FAIL"));
    }

    public List<Check> checks() {
        return checks;
    }

    private long memAvailableMb() {
        Proc.Result r = toolRun(List.of(), "grep", "MemAvailable", "/proc/meminfo");
        String kb = r.outTrim().replaceAll("[^0-9]", "");
        return kb.isEmpty() ? -1 : Long.parseLong(kb) / 1024;
    }

    private void capability(String name, List<String> flags, String script) {
        Proc.Result r = toolRun(flags, "sh", "-c", script);
        checks.add(new Check("kernel capability: " + name, r.ok() ? "SUPPORTED" : "UNSUPPORTED",
                (r.ok() ? r.outTrim() : r.err().strip()).lines().findFirst().orElse("")));
    }

    private Proc.Result toolRun(List<String> flags, String... cmd) {
        List<String> args = new ArrayList<>(List.of("run", "--rm"));
        args.addAll(flags);
        args.add(Images.TOOLS);
        args.addAll(List.of(cmd));
        return docker.run(Duration.ofSeconds(60), args);
    }

    private void add(String name, boolean ok, String detail) {
        checks.add(new Check(name, ok ? "PASS" : "FAIL", detail));
    }
}
