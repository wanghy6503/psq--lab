package poc.infra;

import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class VersionsLockTest {

    @Test
    public void writingBuiltImagesKeepsEverythingAboveIntact() throws Exception {
        Path dir = Files.createTempDirectory("lock");
        String head = "# comment kept\nresolved_at: \"2026-12-08\"\npackages:\n  patroni: 4.1.5-3.pgdg13+1\n";
        Files.writeString(dir.resolve("versions.lock.yaml"), head + "\nbuilt_images: {}\n");
        String previous = System.getProperty("poc.home");
        System.setProperty("poc.home", dir.toString());
        try {
            VersionsLock lock = VersionsLock.load(Home.detect());
            lock.writeBuiltImages(Map.of("tools", "pgpoc/tools:poc@sha256:abc"));
            String text = Files.readString(dir.resolve("versions.lock.yaml"));
            assertThat(text).startsWith(head);
            assertThat(VersionsLock.load(Home.detect()).builtImages()).containsEntry("tools", "pgpoc/tools:poc@sha256:abc");
            assertThat(VersionsLock.load(Home.detect()).text("packages.patroni")).isEqualTo("4.1.5-3.pgdg13+1");
        } finally {
            if (previous == null) {
                System.clearProperty("poc.home");
            } else {
                System.setProperty("poc.home", previous);
            }
        }
    }
}
