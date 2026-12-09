package poc.datagen;

import java.util.List;

/**
 * What a generated data set claims to contain.
 *
 * <p>The manifest is written once, when the data is generated, and is the thing a loaded database
 * is later compared against. Its row counts and hashes are computed from the generated values, not
 * read back from any database, so agreement between the two is evidence rather than a tautology.
 */
public record Manifest(int schemaVersion,
                       String datasetId,
                       String generatorVersion,
                       long seed,
                       int scaleCustomers,
                       String profile,
                       String baseTime,
                       String dictionaryHash,
                       boolean comparisonModels,
                       int chunkEntities,
                       int chunkCount,
                       List<TableManifest> tables) {

    public static final int SCHEMA_VERSION = 1;

    public record TableManifest(String table,
                                List<String> columns,
                                List<String> primaryKey,
                                long rowCount,
                                String rootHash,
                                List<ChunkManifest> chunks) {
    }

    public record ChunkManifest(int chunkId, String file, long rowCount, String checksum) {
    }

    public TableManifest table(String qualifiedName) {
        return tables.stream()
                .filter(t -> t.table().equals(qualifiedName))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no table " + qualifiedName + " in manifest"));
    }
}
