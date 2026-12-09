package poc.datagen;

import java.util.List;

/**
 * The outcome of comparing a loaded database against the manifest of the data set it was loaded
 * from. Everything here is plain data so a caller can serialise it into a run record unchanged.
 */
public record VerifyResult(String datasetId,
                           boolean matched,
                           List<TableCheck> tables,
                           List<String> problems) {

    /**
     * One table's comparison. The row hash is computed by the database from what it actually
     * stores, using the same canonical form the generator used, so a disagreement means the stored
     * value differs and not merely that the two sides wrote it down differently.
     */
    public record TableCheck(String table,
                             long expectedRows,
                             long actualRows,
                             String expectedRootHash,
                             String actualRootHash) {

        public boolean rowsMatch() {
            return expectedRows == actualRows;
        }

        public boolean hashMatches() {
            return expectedRootHash.equals(actualRootHash);
        }

        public boolean matched() {
            return rowsMatch() && hashMatches();
        }
    }
}
