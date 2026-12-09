package poc.datagen;

import org.testng.annotations.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The same seed has to produce the same data whoever generates it. These runs differ in the number
 * of workers and in how the work is cut into chunks, which are exactly the two things that must not
 * reach the data.
 */
public class DeterminismTest {

    private static final DatasetSpec BASE = DatasetSpec.correlated(20261207L, 400).withChunkEntities(200);

    @Test
    public void workerCountDoesNotChangeTheData() throws IOException {
        Map<String, String> one = rootHashes(BASE, 1);
        Map<String, String> four = rootHashes(BASE, 4);
        assertThat(four).isEqualTo(one);
    }

    @Test
    public void chunkSizeDoesNotChangeTheData() throws IOException {
        Map<String, String> wide = rootHashes(BASE.withChunkEntities(400), 1);
        Map<String, String> narrow = rootHashes(BASE.withChunkEntities(37), 3);
        assertThat(narrow).isEqualTo(wide);
    }

    @Test
    public void rowCountsFollowTheDeclaredMix() throws IOException {
        Manifest m = generate(BASE, 2);
        assertThat(m.table(Tables.CUSTOMER_REGISTRY.qualifiedName()).rowCount()).isEqualTo(400);
        assertThat(m.table(Tables.DB_CIFCMP_DDS.qualifiedName()).rowCount()).isEqualTo(40);
        assertThat(m.table(Tables.DB_CIFPSN_DDS.qualifiedName()).rowCount()).isEqualTo(360);
        assertThat(m.table(Tables.CUSTOMER_ATTR_AUDIT.qualifiedName()).rowCount()).isEqualTo(800);
        assertThat(m.table(Tables.ECIF_CAMR_META.qualifiedName()).rowCount()).isEqualTo(256);
        assertThat(m.table(Tables.ACCOUNT_OWNER.qualifiedName()).rowCount())
                .isEqualTo(m.table(Tables.DB_ACTPSN_DDS.qualifiedName()).rowCount()
                        + m.table(Tables.DB_ACTCMP_DDS.qualifiedName()).rowCount());
    }

    @Test
    public void theComparisonShapesHoldTheSameAttributesAsTheMainOne() throws IOException {
        Manifest m = generate(BASE.withComparisonModels(true), 2);
        long documents = m.table(Tables.ECIF_CUST_ATTR.qualifiedName()).rowCount();
        assertThat(m.table(Tables.CUST_ATTR_ENVELOPE.qualifiedName()).rowCount()).isEqualTo(documents);

        long attributes = 0;
        for (long ordinal = 0; ordinal < BASE.scaleCustomers(); ordinal++) {
            attributes += Generator.attributeQuota(ordinal);
        }
        assertThat(m.table(Tables.CUST_ATTR_VALUE.qualifiedName()).rowCount()).isEqualTo(attributes);
    }

    @Test
    public void theIdentifierChangesWhenAnythingAboutTheDataChanges() {
        assertThat(BASE.datasetId()).isEqualTo(BASE.datasetId());
        assertThat(DatasetSpec.correlated(20261207L, 400).withChunkEntities(200).datasetId())
                .isEqualTo(BASE.datasetId());
        assertThat(DatasetSpec.correlated(20261208L, 400).datasetId()).isNotEqualTo(BASE.datasetId());
        assertThat(DatasetSpec.correlated(20261207L, 401).datasetId()).isNotEqualTo(BASE.datasetId());
        assertThat(BASE.withComparisonModels(true).datasetId()).isNotEqualTo(BASE.datasetId());
    }

    @Test
    public void everyChunkCarriesItsOwnChecksumAndRowCount() throws IOException {
        Manifest m = generate(BASE, 2);
        Manifest.TableManifest registry = m.table(Tables.CUSTOMER_REGISTRY.qualifiedName());
        assertThat(registry.chunks()).hasSize(2);
        assertThat(registry.chunks().stream().mapToLong(Manifest.ChunkManifest::rowCount).sum())
                .isEqualTo(registry.rowCount());
        assertThat(registry.chunks().getFirst().checksum())
                .isNotEqualTo(registry.chunks().getLast().checksum());
    }

    private static Map<String, String> rootHashes(DatasetSpec spec, int workers) throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        for (Manifest.TableManifest t : generate(spec, workers).tables()) {
            out.put(t.table(), t.rootHash() + ":" + t.rowCount());
        }
        return out;
    }

    private static Manifest generate(DatasetSpec spec, int workers) throws IOException {
        Path dir = Files.createTempDirectory("datagen-test");
        dir.toFile().deleteOnExit();
        return Datasets.generate(spec, dir, workers);
    }
}
