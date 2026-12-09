package poc.infra;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

/** Read access to the version lock file, plus the one section the CLI writes back (built images). */
public final class VersionsLock {

    private final Path file;
    private final JsonNode root;

    private VersionsLock(Path file, JsonNode root) {
        this.file = file;
        this.root = root;
    }

    public static VersionsLock load(Home home) {
        Path f = home.project("versions.lock.yaml");
        return new VersionsLock(f, Json.readYaml(f));
    }

    public String text(String dottedPath) {
        JsonNode n = root;
        for (String part : dottedPath.split("\\.")) {
            n = n.path(part);
        }
        if (n.isMissingNode() || n.isNull()) {
            throw new IllegalStateException("versions.lock.yaml has no value for " + dottedPath);
        }
        return n.asText();
    }

    public JsonNode node(String dottedPath) {
        JsonNode n = root;
        for (String part : dottedPath.split("\\.")) {
            n = n.path(part);
        }
        return n;
    }

    public String track(String track, String key) {
        return text("tracks." + track + "." + key);
    }

    public Map<String, String> builtImages() {
        Map<String, String> m = new TreeMap<>();
        root.path("built_images").properties().forEach(e -> m.put(e.getKey(), e.getValue().asText()));
        return m;
    }

    /**
     * Rewrites the trailing {@code built_images} section with the given image ids. That section is
     * always the last one in the file, so comments and ordering of everything above are preserved.
     */
    public void writeBuiltImages(Map<String, String> images) {
        try {
            String text = Files.readString(file);
            int idx = text.indexOf("\nbuilt_images:");
            if (idx < 0) {
                throw new IllegalStateException("versions.lock.yaml lacks a built_images section");
            }
            StringBuilder sb = new StringBuilder(text.substring(0, idx + 1)).append("built_images:");
            if (images.isEmpty()) {
                sb.append(" {}\n");
            } else {
                sb.append('\n');
                new TreeMap<>(images).forEach((k, v) -> sb.append("  ").append(k).append(": ").append(v).append('\n'));
            }
            Files.writeString(file, sb.toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
