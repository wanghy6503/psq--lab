package poc.scenario;

/**
 * One executable verification. The runner always calls {@link #cleanup} after {@link #prepare},
 * whatever happens in between, and records any exception as a FAIL with its message.
 */
public interface Scenario {

    default void prepare(ScenarioContext ctx) throws Exception {
    }

    void execute(ScenarioContext ctx) throws Exception;

    /** Judges the outcome from evidence collected during execution. */
    Verdict verify(ScenarioContext ctx) throws Exception;

    default void cleanup(ScenarioContext ctx) throws Exception {
    }
}
