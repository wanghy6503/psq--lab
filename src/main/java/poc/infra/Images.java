package poc.infra;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Builds the project images from the locked versions and records the resulting image ids. */
public final class Images {

    public record Spec(String key, String tag, String context, String dockerfile, Map<String, String> args) {
    }

    private final Home home;
    private final VersionsLock lock;
    private final Docker docker;

    public Images(Home home, VersionsLock lock, Docker docker) {
        this.home = home;
        this.lock = lock;
        this.docker = docker;
    }

    public static String pgNode(String track) {
        return "pgpoc/pg-node:" + track;
    }

    public static final String REPO = "pgpoc/repo:poc";
    public static final String PGBOUNCER = "pgpoc/pgbouncer:poc";
    public static final String TOOLS = "pgpoc/tools:poc";
    public static final String HARNESS = "pgpoc/harness:poc";

    public List<Spec> specs(List<String> tracks) {
        String debian = lock.text("base_images.debian");
        List<Spec> specs = new ArrayList<>();
        for (String track : tracks) {
            Map<String, String> a = new LinkedHashMap<>();
            a.put("DEBIAN_IMAGE", debian);
            a.put("PG_MAJOR", lock.track(track, "pg_major"));
            a.put("PG_VERSION", lock.track(track, "postgresql"));
            a.put("PGAUDIT_VERSION", lock.track(track, "pgaudit"));
            a.put("CREDCHECK_VERSION", lock.track(track, "credcheck"));
            a.put("PGBACKREST_VERSION", lock.text("packages.pgbackrest"));
            a.put("PATRONI_VERSION", lock.text("packages.patroni"));
            specs.add(new Spec("pg-node-" + track, pgNode(track), "infra/images/pg-node", null, a));
        }
        specs.add(new Spec("repo", REPO, "infra/images/repo", null, Map.of(
                "DEBIAN_IMAGE", debian,
                "PGBACKREST_VERSION", lock.text("packages.pgbackrest"),
                "PGBACKREST_EXPORTER_URL", lock.text("binaries.pgbackrest_exporter.url"),
                "PGBACKREST_EXPORTER_SHA256", lock.text("binaries.pgbackrest_exporter.sha256"))));
        specs.add(new Spec("pgbouncer", PGBOUNCER, "infra/images/pgbouncer", null, Map.of(
                "DEBIAN_IMAGE", debian,
                "PGBOUNCER_VERSION", lock.text("packages.pgbouncer"))));
        specs.add(new Spec("tools", TOOLS, "infra/images/tools", null, Map.of("DEBIAN_IMAGE", debian)));
        specs.add(new Spec("harness", HARNESS, ".", "infra/images/harness/Dockerfile", Map.of(
                "TEMURIN_JDK", lock.text("base_images.temurin_jdk"),
                "TEMURIN_JRE", lock.text("base_images.temurin_jre"))));
        return specs;
    }

    /** Builds one image and returns its id (sha256 digest of the image config). */
    public String build(Spec s) {
        List<String> args = new ArrayList<>(List.of("build", "--pull=false", "-t", s.tag()));
        s.args().forEach((k, v) -> {
            args.add("--build-arg");
            args.add(k + "=" + v);
        });
        if (s.dockerfile() != null) {
            args.add("-f");
            args.add(home.project(s.dockerfile()).toString());
        }
        args.add(home.project(s.context()).toString());
        docker.run(Duration.ofMinutes(30), args).check();
        return docker.run("image", "inspect", "-f", "{{.Id}}", s.tag()).check().outTrim();
    }

    public boolean present(String tag) {
        return docker.exists("image", tag);
    }
}
