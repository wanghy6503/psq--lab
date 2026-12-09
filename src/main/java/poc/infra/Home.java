package poc.infra;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Filesystem locations used by the CLI.
 *
 * <ul>
 *   <li>project home: the project tree (compose files, inventories, migrations, catalog). Inside the
 *       harness container this is the mounted checkout in development or the copy baked into the
 *       image for portable bundles.</li>
 *   <li>work dir: a named Docker volume holding generated env files, ledgers and raw run evidence, so
 *       fsync-sensitive writes never cross a host file-sharing layer.</li>
 *   <li>export dir: {@code out/} under the project home, where finished evidence is copied for people
 *       to read.</li>
 * </ul>
 */
public final class Home {

    private final Path project;
    private final Path work;

    private Home(Path project, Path work) {
        this.project = project;
        this.work = work;
    }

    public static Home detect() {
        String home = firstNonBlank(System.getenv("POC_HOME"), System.getProperty("poc.home"), ".");
        Path project = Path.of(home).toAbsolutePath().normalize();
        String workEnv = firstNonBlank(System.getenv("POC_WORK"), System.getProperty("poc.work"), null);
        Path work = workEnv != null ? Path.of(workEnv) : project.resolve("out/work");
        return new Home(project, work.toAbsolutePath().normalize());
    }

    public Path project() {
        return project;
    }

    public Path project(String relative) {
        return project.resolve(relative);
    }

    public Path work(String relative) {
        Path p = work.resolve(relative);
        mkdirs(p.getParent());
        return p;
    }

    public Path workDir(String relative) {
        Path p = work.resolve(relative);
        mkdirs(p);
        return p;
    }

    /** Directory under {@code out/} in the project tree, or null when the project tree is read-only. */
    public Path exportDir(String relative) {
        Path p = project.resolve("out").resolve(relative);
        try {
            Files.createDirectories(p);
            return Files.isWritable(p) ? p : null;
        } catch (IOException e) {
            return null;
        }
    }

    private static void mkdirs(Path p) {
        try {
            Files.createDirectories(p);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }
}
