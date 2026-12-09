package poc.scenario;

import java.util.ArrayList;
import java.util.List;

/** Accumulates named assertions so a verdict lists every check, not only the first failure. */
public final class Checks {

    private final List<String> passed = new ArrayList<>();
    private final List<String> failed = new ArrayList<>();
    private final List<String> hard = new ArrayList<>();

    public Checks expect(boolean condition, String description) {
        (condition ? passed : failed).add(description);
        return this;
    }

    /** A safety property: when violated it is also recorded as a hard failure. */
    public Checks safety(boolean condition, String description) {
        expect(condition, description);
        if (!condition) {
            hard.add(description);
        }
        return this;
    }

    public List<String> passed() {
        return passed;
    }

    public List<String> failed() {
        return failed;
    }

    public List<String> hard() {
        return hard;
    }
}
