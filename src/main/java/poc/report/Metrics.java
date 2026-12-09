package poc.report;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;

/** Flattens a recorded metrics object into dotted leaf names so it can be put in a table cell. */
public final class Metrics {

    private Metrics() {
    }

    public static Map<String, String> flatten(JsonNode node) {
        Map<String, String> out = new LinkedHashMap<>();
        if (node != null && node.isObject()) {
            walk("", node, out);
        }
        return out;
    }

    private static void walk(String prefix, JsonNode node, Map<String, String> out) {
        node.properties().forEach(e -> {
            String key = prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey();
            JsonNode v = e.getValue();
            if (v.isObject()) {
                walk(key, v, out);
            } else if (v.isArray()) {
                // An empty collection is itself the interesting measurement in several scenarios
                // ("no targets down", "no alerts firing"), so it is kept rather than dropped.
                out.put(key, v.isEmpty() ? "[]" : "[" + v.size() + " 筆]");
            } else if (!v.isNull()) {
                out.put(key, v.asText());
            }
        });
    }

    /** Up to {@code limit} leaves rendered as {@code name=value}, with a marker when truncated. */
    public static String summarise(JsonNode node, int limit) {
        Map<String, String> flat = flatten(node);
        if (flat.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Map.Entry<String, String> e : flat.entrySet()) {
            if (n == limit) {
                sb.append(" …（其餘見 result.json）");
                break;
            }
            if (n > 0) {
                sb.append("；");
            }
            sb.append(e.getKey()).append('=').append(e.getValue());
            n++;
        }
        return sb.toString();
    }
}
