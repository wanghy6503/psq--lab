package poc.datagen;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Deterministic values derived from a key rather than drawn from a stream.
 *
 * <p>Every value is a function of the seed, the table, the ordinal of the entity and the name of
 * the field. Nothing depends on how many workers are running, on the order in which entities are
 * visited, or on the wall clock, so the same seed produces the same data set however the work is
 * divided up.
 */
public final class Keyed {

    private static final long GOLDEN = 0x9E3779B97F4A7C15L;
    private static final long FIELD_MIX = 0xBF58476D1CE4E5B9L;

    private final long seed;

    public Keyed(long seed) {
        this.seed = seed;
    }

    /** The value source for one entity of one table. */
    public Stream of(String table, long ordinal) {
        byte[] key = (seed + "|" + table + "|" + ordinal).getBytes(StandardCharsets.UTF_8);
        byte[] digest = Canonical.sha256(key);
        long base = 0;
        for (int i = 0; i < 8; i++) {
            base = (base << 8) | (digest[i] & 0xFFL);
        }
        return new Stream(base);
    }

    public long seed() {
        return seed;
    }

    public static final class Stream {

        private final long base;

        private Stream(long base) {
            this.base = base;
        }

        public long num(String field, int element) {
            return splitmix(base ^ (fnv(field) * GOLDEN) ^ (element * FIELD_MIX));
        }

        public long num(String field) {
            return num(field, 0);
        }

        /** A value in [0, bound), evenly spread. */
        public int bounded(String field, int element, int bound) {
            return (int) Math.floorMod(num(field, element), (long) bound);
        }

        public int bounded(String field, int bound) {
            return bounded(field, 0, bound);
        }

        /** A value in [0, 1). */
        public double unit(String field, int element) {
            return (num(field, element) >>> 11) * 0x1.0p-53;
        }

        public double unit(String field) {
            return unit(field, 0);
        }

        public boolean chance(String field, double probability) {
            return unit(field, 0) < probability;
        }

        public <T> T pick(String field, List<T> options) {
            return options.get(bounded(field, options.size()));
        }

        /**
         * A sample of {@code count} distinct positions below {@code size}, chosen without
         * replacement. The partial shuffle keeps the result a function of the key alone.
         */
        public int[] sample(String field, int size, int count) {
            int take = Math.min(count, size);
            int[] pool = new int[size];
            for (int i = 0; i < size; i++) {
                pool[i] = i;
            }
            for (int i = 0; i < take; i++) {
                int j = i + bounded(field, i, size - i);
                int t = pool[i];
                pool[i] = pool[j];
                pool[j] = t;
            }
            int[] out = new int[take];
            System.arraycopy(pool, 0, out, 0, take);
            return out;
        }

        private static long splitmix(long x) {
            long z = x + GOLDEN;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            return z ^ (z >>> 31);
        }

        private static long fnv(String s) {
            long h = 0xCBF29CE484222325L;
            byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
            for (byte b : bytes) {
                h = (h ^ (b & 0xFFL)) * 0x100000001B3L;
            }
            return h;
        }
    }
}
