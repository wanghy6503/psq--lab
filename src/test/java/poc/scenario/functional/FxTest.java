package poc.scenario.functional;

import org.testng.annotations.Test;
import poc.datagen.DatasetSpec;
import poc.datagen.Generator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The parts of the scenario plumbing that can be wrong without a database being involved.
 *
 * <p>The first of these matters most: a scenario creates and deletes rows in the same tables the
 * loaded data set lives in, and the only thing keeping them apart is that their identifiers cannot
 * collide. That is checked here against the generator rather than asserted in a comment.
 */
public class FxTest {

    @Test
    public void fixtureIdentifiersCannotCollideWithGeneratedOnes() {
        // Five million customers is the largest size the evaluation describes.
        long largest = 5_000_000;
        String lastGeneratedPerson = Generator.personId(DatasetSpec.personSequence(largest));
        String lastGeneratedCompany = Generator.companyId(DatasetSpec.companySequence(largest));

        assertThat(Fx.personId(0)).isGreaterThan(lastGeneratedPerson);
        assertThat(Fx.personId(999)).isGreaterThan(lastGeneratedPerson);
        assertThat(Fx.companyId(0)).isGreaterThan(lastGeneratedCompany);
        assertThat(Fx.companyId(999)).isGreaterThan(lastGeneratedCompany);
    }

    @Test
    public void fixtureIdentifiersMatchThePatternTheCleanUpRemoves() {
        assertThat(Fx.personId(7)).startsWith(Fx.FIXTURE_PERSON_PREFIX).hasSize(10);
        assertThat(Fx.companyId(7)).startsWith(Fx.FIXTURE_COMPANY_PREFIX).hasSize(8);
        assertThat(Fx.personCustId(7)).startsWith("P:T9");
        assertThat(Fx.companyCustId(7)).startsWith("C:T9");
    }

    @Test
    public void fixtureAccountNumbersAreAboveEveryGeneratedOne() {
        // Generated accounts are twenty apart, one block per customer.
        long highestGenerated = (5_000_000L + 1) * 20 + 14;
        assertThat(Fx.FIXTURE_ACCOUNT_BASE).isGreaterThan(highestGenerated);
    }

    @Test
    public void aRequestIdentifierCarriesTheMomentItWasMade() {
        long when = 1_796_000_000_000L;
        UUID id = Fx.uuidV7(when);
        assertThat(id.version()).isEqualTo(7);
        assertThat(id.variant()).isEqualTo(2);
        long carried = 0;
        for (int i = 0; i < 6; i++) {
            carried = (carried << 8) | ((id.getMostSignificantBits() >>> (8 * (7 - i))) & 0xFF);
        }
        assertThat(carried).isEqualTo(when);
    }

    @Test
    public void twoRequestIdentifiersMadeAtTheSameMomentDiffer() {
        assertThat(Fx.uuidV7(1_796_000_000_000L)).isNotEqualTo(Fx.uuidV7(1_796_000_000_000L));
    }

    @Test
    public void theIntentHashFollowsTheIntentAndNothingElse() {
        String a = Fx.intentHash("UPSERT", "P:T900000001", "{\"1016\":\"1\"}", "actor");
        assertThat(Fx.intentHash("UPSERT", "P:T900000001", "{\"1016\":\"1\"}", "actor")).isEqualTo(a);
        assertThat(Fx.intentHash("PATCH", "P:T900000001", "{\"1016\":\"1\"}", "actor")).isNotEqualTo(a);
        assertThat(Fx.intentHash("UPSERT", "P:T900000002", "{\"1016\":\"1\"}", "actor")).isNotEqualTo(a);
        assertThat(Fx.intentHash("UPSERT", "P:T900000001", "{\"1016\":\"2\"}", "actor")).isNotEqualTo(a);
        assertThat(Fx.intentHash("UPSERT", "P:T900000001", "{\"1016\":\"1\"}", "other")).isNotEqualTo(a);
        assertThat(a).hasSize(64);
    }

    @Test
    public void aDocumentIsAssembledFromItsAttributes() {
        assertThat(Fx.document(new java.util.LinkedHashMap<>(Map.of()))).isEqualTo("{}");
        java.util.LinkedHashMap<String, String> values = new java.util.LinkedHashMap<>();
        values.put("1016", "\"1\"");
        values.put("1028", "123.45");
        assertThat(Fx.document(values)).isEqualTo("{\"1016\":\"1\",\"1028\":123.45}");
    }

    @Test
    public void everySampleValueSuitsTheDefinitionItWasMadeFor() {
        for (char kind : new char[]{'P', 'C'}) {
            Map<String, String> document = Fx.sampleDocument(kind);
            assertThat(document).hasSize(poc.datagen.Definitions.ValueType.values().length);
            document.forEach((code, value) -> {
                poc.datagen.Definitions.Definition d = poc.datagen.Definitions.byCode(code);
                assertThat(d.appliesTo(kind)).isTrue();
                switch (d.valueType()) {
                    case STRING -> assertThat(value).startsWith("\"");
                    case NUMBER -> assertThat(value).matches("-?[0-9.]+");
                    case BOOLEAN -> assertThat(value).isIn("true", "false");
                    case DATE -> assertThat(value).matches("\"[0-9]{4}-[0-9]{2}-[0-9]{2}\"");
                    case ARRAY -> assertThat(value).startsWith("[").endsWith("]");
                    case OBJECT -> assertThat(value).startsWith("{").endsWith("}");
                }
            });
        }
    }

    @Test
    public void anOptionValueIsOneTheDefinitionOffers() {
        poc.datagen.Definitions.Definition option =
                Fx.definition('P', poc.datagen.Definitions.ValueType.STRING, true, false);
        assertThat(Fx.sampleValue(option))
                .isEqualTo("\"" + option.options().getFirst() + "\"");
    }

    @Test
    public void quotedFieldsSurviveReadingTheMappingCatalogue() throws Exception {
        Path file = Files.createTempFile("mapping", ".csv");
        String q = "\"";
        Files.writeString(file,
                "a,b,c\n"
                + "plain," + q + "holds, a comma" + q + "," + q + "holds " + q + q + "quotes" + q + q + q + "\n"
                + q + "spans\ntwo lines" + q + ",x,y\n");
        List<Map<String, String>> rows = Fx.readCsv(file);
        assertThat(rows).hasSize(2);
        assertThat(rows.getFirst()).containsEntry("b", "holds, a comma")
                .containsEntry("c", "holds \"quotes\"");
        assertThat(rows.getLast()).containsEntry("a", "spans\ntwo lines");
        Files.deleteIfExists(file);
    }
}
