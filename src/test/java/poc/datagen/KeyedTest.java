package poc.datagen;

import org.testng.annotations.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/** Values come from a key, so nothing about how or when they are asked for can change them. */
public class KeyedTest {

    @Test
    public void theSameKeyAlwaysGivesTheSameValue() {
        Keyed a = new Keyed(7L);
        Keyed b = new Keyed(7L);
        assertThat(a.of("t", 42).num("field", 3)).isEqualTo(b.of("t", 42).num("field", 3));
        assertThat(a.of("t", 42).num("field", 3)).isNotEqualTo(a.of("t", 43).num("field", 3));
        assertThat(a.of("t", 42).num("field", 3)).isNotEqualTo(a.of("t", 42).num("other", 3));
        assertThat(new Keyed(8L).of("t", 42).num("field", 3))
                .isNotEqualTo(a.of("t", 42).num("field", 3));
    }

    @Test
    public void readingOutOfOrderGivesTheSameValues() {
        Keyed.Stream k = new Keyed(11L).of("t", 1);
        long third = k.num("f", 2);
        long first = k.num("f", 0);
        Keyed.Stream fresh = new Keyed(11L).of("t", 1);
        assertThat(fresh.num("f", 0)).isEqualTo(first);
        assertThat(fresh.num("f", 2)).isEqualTo(third);
    }

    @Test
    public void readingFromManyThreadsGivesTheSameValues() throws Exception {
        List<Callable<long[]>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> {
                long[] values = new long[200];
                Keyed keyed = new Keyed(99L);
                for (int o = 0; o < values.length; o++) {
                    values[o] = keyed.of("customer", o).num("name");
                }
                return values;
            });
        }
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            List<Future<long[]>> futures = new ArrayList<>();
            tasks.forEach(t -> futures.add(pool.submit(t)));
            long[] expected = futures.getFirst().get();
            for (Future<long[]> f : futures) {
                assertThat(f.get()).isEqualTo(expected);
            }
        }
    }

    @Test
    public void aSampleIsDistinctAndWithinRange() {
        int[] picked = new Keyed(5L).of("t", 1).sample("attrs", 192, 96);
        assertThat(picked).hasSize(96);
        assertThat(Arrays.stream(picked).distinct().count()).isEqualTo(96);
        assertThat(Arrays.stream(picked).min().orElseThrow()).isGreaterThanOrEqualTo(0);
        assertThat(Arrays.stream(picked).max().orElseThrow()).isLessThan(192);
    }

    @Test
    public void aSampleLargerThanThePoolTakesThePool() {
        assertThat(new Keyed(5L).of("t", 1).sample("attrs", 10, 50)).hasSize(10);
    }

    @Test
    public void aPrimaryKeyOrdersTheWayTheDatabaseOrdersIt() {
        String companyKey = ChunkWriter.keyOf(Tables.ACCOUNT_OWNER,
                new Object[]{"C:T0000001", "C", 200L, null, 200L});
        String personKey = ChunkWriter.keyOf(Tables.ACCOUNT_OWNER,
                new Object[]{"P:T000000001", "P", 20L, 20L, null});
        assertThat(Canonical.byteOrder().compare(companyKey, personKey)).isNegative();

        String earlier = ChunkWriter.keyOf(Tables.CUSTOMER_ATTR_AUDIT, auditRow(
                1L, Instant.parse("2026-01-01T00:00:00Z")));
        String later = ChunkWriter.keyOf(Tables.CUSTOMER_ATTR_AUDIT, auditRow(
                1L, Instant.parse("2026-02-01T00:00:00Z")));
        assertThat(Canonical.byteOrder().compare(earlier, later)).isNegative();

        String lowId = ChunkWriter.keyOf(Tables.CUSTOMER_ATTR_AUDIT, auditRow(
                9L, Instant.parse("2026-01-01T00:00:00Z")));
        String highId = ChunkWriter.keyOf(Tables.CUSTOMER_ATTR_AUDIT, auditRow(
                10L, Instant.parse("2026-01-01T00:00:00Z")));
        assertThat(Canonical.byteOrder().compare(lowId, highId)).isNegative();
    }

    @Test
    public void theFieldFormKeepsAnEmptyStringApartFromAnAbsentValue() {
        assertThat(ChunkWriter.csvField("")).isEqualTo("\"\"");
        assertThat(ChunkWriter.csvField(null)).isEmpty();
        assertThat(ChunkWriter.csvField("a\"b")).isEqualTo("\"a\"\"b\"");
        assertThat(ChunkWriter.csvField(Boolean.TRUE)).isEqualTo("t");
    }

    private static Object[] auditRow(long auditId, Instant at) {
        Object[] row = new Object[Tables.CUSTOMER_ATTR_AUDIT.columns().size()];
        row[Tables.CUSTOMER_ATTR_AUDIT.indexOf("audit_id")] = auditId;
        row[Tables.CUSTOMER_ATTR_AUDIT.indexOf("at")] = at;
        return row;
    }
}
