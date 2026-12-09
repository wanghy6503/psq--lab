package poc.datagen;

import org.testng.annotations.Test;

import java.util.EnumMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The dictionary is a fixed thing; its quotas and its pinned codes are part of the contract. */
public class DefinitionsTest {

    @Test
    public void thereAreTwoHundredAndFiftySixDistinctDefinitions() {
        assertThat(Definitions.all()).hasSize(256);
        assertThat(Definitions.all().stream().map(Definitions.Definition::atrno).distinct().count())
                .isEqualTo(256);
    }

    @Test
    public void theValueTypeQuotasAreExact() {
        Map<Definitions.ValueType, Integer> counts = new EnumMap<>(Definitions.ValueType.class);
        Definitions.all().forEach(d -> counts.merge(d.valueType(), 1, Integer::sum));
        assertThat(counts).containsEntry(Definitions.ValueType.STRING, 128)
                .containsEntry(Definitions.ValueType.NUMBER, 64)
                .containsEntry(Definitions.ValueType.BOOLEAN, 32)
                .containsEntry(Definitions.ValueType.DATE, 16)
                .containsEntry(Definitions.ValueType.ARRAY, 8)
                .containsEntry(Definitions.ValueType.OBJECT, 8);
        assertThat(Definitions.all().stream().filter(Definitions.Definition::hasOptions).count())
                .isEqualTo(64);
    }

    @Test
    public void bothKindsOfCustomerHaveTheSameNumberOfDefinitionsToChooseFrom() {
        assertThat(Definitions.forKind('P')).hasSize(192);
        assertThat(Definitions.forKind('C')).hasSize(192);
    }

    @Test
    public void thePinnedCodesCarryTheShapeTheEvaluationExpects() {
        Definitions.Definition risk = Definitions.byCode(Definitions.RISK_GRADE);
        assertThat(risk.valueType()).isEqualTo(Definitions.ValueType.STRING);
        assertThat(risk.hasOptions()).isTrue();
        assertThat(risk.custScope()).isEqualTo('A');

        Definitions.Definition income = Definitions.byCode(Definitions.ANNUAL_INCOME);
        assertThat(income.valueType()).isEqualTo(Definitions.ValueType.NUMBER);
        assertThat(income.custScope()).isEqualTo('P');
        assertThat(income.numericPrecision()).isEqualTo(10);
        assertThat(income.numericScale()).isEqualTo(2);

        Definitions.Definition state = Definitions.byCode(Definitions.COMPANY_STATE);
        assertThat(state.hasOptions()).isTrue();
        assertThat(state.custScope()).isEqualTo('C');
        assertThat(state.appliesTo('P')).isFalse();
    }

    @Test
    public void theDictionaryHashFollowsTheDictionary() {
        assertThat(Definitions.dictionaryHash()).hasSize(64)
                .isEqualTo(Definitions.dictionaryHash());
    }

    @Test
    public void theAttributeCountQuotaFillsEachBlockExactly() {
        Map<Integer, Integer> counts = new java.util.LinkedHashMap<>();
        for (long ordinal = 0; ordinal < 10_000; ordinal++) {
            counts.merge(Generator.attributeQuota(ordinal), 1, Integer::sum);
        }
        assertThat(counts).containsEntry(0, 500).containsEntry(8, 1500)
                .containsEntry(24, 6000).containsEntry(48, 1500).containsEntry(96, 500);
    }

    @Test
    public void theCustomerMixIsNinetyToTen() {
        int companies = 0;
        for (long ordinal = 0; ordinal < 1000; ordinal++) {
            if (DatasetSpec.isCompany(ordinal)) {
                companies++;
            }
        }
        assertThat(companies).isEqualTo(100);
        assertThat(DatasetSpec.personSequence(0)).isZero();
        assertThat(DatasetSpec.personSequence(10)).isEqualTo(9);
        assertThat(DatasetSpec.companySequence(9)).isZero();
        assertThat(DatasetSpec.companySequence(19)).isEqualTo(1);
    }
}
