package poc.scenario.functional;

import poc.scenario.ScenarioRegistry;

import java.util.List;

/**
 * Functional scenarios (schema, dynamic attributes, indexes, transactions, partitions, data).
 *
 * <p>The order is the order the suite runs them in, and it is chosen rather than alphabetical.
 * Comparisons that depend on the data set holding exactly what was loaded into it come before
 * anything that writes, even though every scenario that writes removes its own rows afterwards.
 * The scenario that rebuilds the whole data set comes last, because the fastest way to recover from
 * a scenario that left something behind is to run it.
 */
public final class FunctionalScenarios {

    private static final List<String> SUITE = List.of("functional");

    private FunctionalScenarios() {
    }

    public static List<ScenarioRegistry.Entry> entries() {
        return List.of(
                entry("SCH-01", SchemaCoverage::new),
                entry("SCH-02", NumericBoundaries::new),
                entry("SCH-03", StringSemantics::new),
                entry("SCH-06", CamrOrdinal::new),
                entry("DAT-01", GeneratorReproducibility::new),
                entry("DAT-03", FullVerification::new),
                entry("JBN-01", AttributeCreation::new),
                entry("JBN-04", ReverseLookup::new),
                entry("JBN-07", UpdateLocality::new),
                entry("JBN-09", KeyRemoval::new),
                entry("JBN-11", NullSemantics::new),
                entry("JBN-12", ConcurrentUpdate::new),
                entry("JBN-15", InvalidInput::new),
                entry("IDX-01", IndexProfileComparison::new),
                entry("IDX-03", ExpressionIndex::new),
                entry("MDL-02", ModelComparison::new),
                entry("I18N-01", ChineseCollation::new),
                entry("TXN-01", AtomicChange::new),
                entry("TXN-02", IdempotentResend::new),
                entry("TXN-03", UnknownOutcome::new),
                entry("PART-01", PartitionRetention::new),
                entry("SEC-02", RoleSeparation::new),
                entry("DAT-08", BaselineReset::new));
    }

    private static ScenarioRegistry.Entry entry(String id, java.util.function.Supplier<poc.scenario.Scenario> factory) {
        return new ScenarioRegistry.Entry(id, SUITE, factory);
    }
}
