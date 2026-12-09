package poc.datagen;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

/**
 * Everything that decides what a data set contains.
 *
 * <p>The identifier is a hash of all of it, with each part length prefixed so that two different
 * splits of the same characters cannot produce the same identifier. Changing any field produces a
 * different data set rather than quietly rewriting the old one.
 */
public record DatasetSpec(long seed,
                          int scaleCustomers,
                          String profile,
                          Instant baseTime,
                          String generatorVersion,
                          int chunkEntities,
                          boolean comparisonModels) {

    /** The correlated main profile. */
    public static final String PROFILE_CORRELATED = "ecif-correlated-v1";

    /**
     * The hand written profile: the first customers carry boundary cases whose expected values are
     * written down separately, so a verification can be checked against something other than the
     * generator that produced it.
     */
    public static final String PROFILE_ORACLE = "oracle-1k";

    public static final String GENERATOR_VERSION = "datagen-1";

    /** The instant every seeded timestamp is measured back from. */
    public static final Instant DEFAULT_BASE_TIME = Instant.parse("2026-12-01T00:00:00Z");

    public DatasetSpec {
        if (scaleCustomers < 1) {
            throw new IllegalArgumentException("a data set needs at least one customer");
        }
        if (chunkEntities < 1) {
            throw new IllegalArgumentException("a chunk needs at least one entity");
        }
        if (!PROFILE_CORRELATED.equals(profile) && !PROFILE_ORACLE.equals(profile)) {
            throw new IllegalArgumentException("unknown profile " + profile);
        }
        if (PROFILE_ORACLE.equals(profile) && scaleCustomers != 1000) {
            throw new IllegalArgumentException("the hand written profile is defined for 1000 customers");
        }
    }

    public static DatasetSpec correlated(long seed, int scaleCustomers) {
        return new DatasetSpec(seed, scaleCustomers, PROFILE_CORRELATED, DEFAULT_BASE_TIME,
                GENERATOR_VERSION, 10_000, false);
    }

    public static DatasetSpec oracle(long seed) {
        return new DatasetSpec(seed, 1000, PROFILE_ORACLE, DEFAULT_BASE_TIME,
                GENERATOR_VERSION, 1000, false);
    }

    public DatasetSpec withComparisonModels(boolean enabled) {
        return new DatasetSpec(seed, scaleCustomers, profile, baseTime, generatorVersion,
                chunkEntities, enabled);
    }

    public DatasetSpec withChunkEntities(int entities) {
        return new DatasetSpec(seed, scaleCustomers, profile, baseTime, generatorVersion,
                entities, comparisonModels);
    }

    public String datasetId() {
        StringBuilder parts = new StringBuilder();
        for (String part : List.of(generatorVersion, profile, Long.toString(seed),
                Integer.toString(scaleCustomers), baseTime.toString(),
                Definitions.dictionaryHash(), Boolean.toString(comparisonModels))) {
            parts.append(part.getBytes(StandardCharsets.UTF_8).length).append(':').append(part).append('|');
        }
        return Canonical.sha256Hex(parts.toString());
    }

    /** Company customers sit at every tenth ordinal, which fixes the ninety to ten split exactly. */
    public static boolean isCompany(long ordinal) {
        return ordinal % 10 == 9;
    }

    public static long personSequence(long ordinal) {
        return ordinal - (ordinal + 1) / 10;
    }

    public static long companySequence(long ordinal) {
        return ordinal / 10;
    }

    public int personCount() {
        return scaleCustomers - companyCount();
    }

    public int companyCount() {
        return (scaleCustomers + 1) / 10;
    }
}
