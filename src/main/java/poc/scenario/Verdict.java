package poc.scenario;

import java.util.List;

/**
 * Outcome of a scenario. {@code hardFailures} lists safety counter-examples (acknowledged write
 * lost, two writable primaries, an effect applied twice, a partially committed transaction); any
 * of them forces FAIL regardless of the status the scenario proposed.
 */
public record Verdict(Status status, String reason, List<String> hardFailures) {

    public enum Status { PASS, FAIL, BLOCKED, INCONCLUSIVE, SKIPPED }

    public Verdict {
        hardFailures = List.copyOf(hardFailures);
        if (!hardFailures.isEmpty()) {
            status = Status.FAIL;
        }
    }

    public static Verdict pass(String reason) {
        return new Verdict(Status.PASS, reason, List.of());
    }

    public static Verdict fail(String reason) {
        return new Verdict(Status.FAIL, reason, List.of());
    }

    public static Verdict blocked(String reason) {
        return new Verdict(Status.BLOCKED, reason, List.of());
    }

    public static Verdict inconclusive(String reason) {
        return new Verdict(Status.INCONCLUSIVE, reason, List.of());
    }

    /**
     * PASS when every check holds, FAIL listing the failed ones otherwise. A scenario that recorded
     * no check at all has no evidence, so it is INCONCLUSIVE rather than passing by default.
     */
    public static Verdict of(Checks checks) {
        if (checks.passed().isEmpty() && checks.failed().isEmpty()) {
            return inconclusive("no check was recorded");
        }
        return checks.failed().isEmpty()
                ? pass(String.join("; ", checks.passed()))
                : new Verdict(Status.FAIL, String.join("; ", checks.failed()), checks.hard());
    }
}
