package poc.datagen;

import org.testng.annotations.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The hand written boundary cases must arrive exactly as written. Each expected value is stated in
 * the fixture, so a defect in the generator cannot make the expectation move with it.
 */
public class OracleFixtureTest {

    private static final DatasetSpec SPEC = DatasetSpec.oracle(20261207L);

    @Test
    public void everyWrittenColumnValueIsProducedExactly() {
        Map<String, Object[]> rows = personRows();
        for (OracleFixture.ColumnCase c : OracleFixture.columnCases()) {
            Object[] row = rows.get(OracleFixture.custId(c.ordinal()));
            assertThat(row).as("customer %s is missing", c.ordinal()).isNotNull();
            Object actual = row[Tables.DB_CIFPSN_DDS.indexOf(c.column())];
            if (c.expectedText() == null) {
                assertThat(actual).as("%s of %s", c.column(), c.ordinal()).isNull();
                continue;
            }
            String text = actual instanceof String s ? s : String.valueOf(actual);
            assertThat(text).as("%s of %s", c.column(), c.ordinal()).isEqualTo(c.expectedText());
            if (actual instanceof String s) {
                assertThat(s.codePointCount(0, s.length())).isEqualTo(c.expectedChars());
                assertThat(s.getBytes(StandardCharsets.UTF_8).length).isEqualTo(c.expectedBytes());
            }
        }
    }

    @Test
    public void theNameAtTheDeclaredLimitIsExactlyAtTheLimit() {
        OracleFixture.ColumnCase atLimit = OracleFixture.columnCases().stream()
                .filter(c -> c.ordinal() == 1 && c.column().equals("db_cifpsn_name"))
                .findFirst().orElseThrow();
        assertThat(atLimit.expectedChars()).isEqualTo(54);
        assertThat(atLimit.expectedBytes()).isEqualTo(54 * 3);
    }

    @Test
    public void theRareNameCarriesASupplementaryPlaneAndAPrivateUseCharacter() {
        OracleFixture.ColumnCase rare = OracleFixture.columnCases().stream()
                .filter(c -> c.ordinal() == 2 && c.column().equals("db_cifpsn_name"))
                .findFirst().orElseThrow();
        assertThat(rare.expectedChars()).isEqualTo(3);
        assertThat(rare.expectedText().codePointAt(0)).isGreaterThan(0xFFFF);
        assertThat(rare.expectedText().codePointAt(2)).isBetween(0xE000, 0xF8FF);
        assertThat(rare.expectedBytes()).isEqualTo(4 + 3 + 3);
    }

    @Test
    public void anEmptyStringIsNotTheSameAsAnAbsentValue() {
        Object[] row = personRows().get(OracleFixture.custId(0));
        assertThat(row[Tables.DB_CIFPSN_DDS.indexOf("db_cifpsn_name")]).isEqualTo("");
        assertThat(row[Tables.DB_CIFPSN_DDS.indexOf("db_cifpsn_addr")]).isNull();
    }

    @Test
    public void everyWrittenAttributeValueIsProducedExactly() {
        Map<String, Canonical.Json> documents = attributeDocuments();
        for (OracleFixture.AttributeCase c : OracleFixture.attributeCases()) {
            Canonical.Json document = documents.get(OracleFixture.custId(c.ordinal()));
            assertThat(document).as("document of %s", c.ordinal()).isNotNull();
            assertThat(document.text())
                    .as("attribute %s of customer %s", c.atrno(), c.ordinal())
                    .contains(Canonical.string(c.atrno()) + ":" + c.expectedCanonical());
        }
    }

    @Test
    public void theCustomerWithNoAttributesCarriesAnEmptyDocument() {
        assertThat(attributeDocuments().get(OracleFixture.custId(8)).text()).isEqualTo("{}");
    }

    @Test
    public void numbersAtTheEndsOfTheirRangeKeepEveryDigit() {
        String document = attributeDocuments().get(OracleFixture.custId(11)).text();
        assertThat(document).contains("\"" + Definitions.ANNUAL_INCOME + "\":99999999.99");
        assertThat(attributeDocuments().get(OracleFixture.custId(10)).text())
                .contains("\"" + Definitions.ANNUAL_INCOME + "\":0");
    }

    private static Map<String, Object[]> personRows() {
        Map<String, Object[]> rows = new LinkedHashMap<>();
        collect(Tables.DB_CIFPSN_DDS, Tables.CUSTOMER_REGISTRY, rows, "db_cifpsn_pidno", "P:");
        return rows;
    }

    private static Map<String, Canonical.Json> attributeDocuments() {
        Generator generator = new Generator(SPEC);
        Map<String, Canonical.Json> out = new LinkedHashMap<>();
        for (long ordinal = 0; ordinal < 20; ordinal++) {
            generator.customer(ordinal, (table, values) -> {
                if (table.qualifiedName().equals(Tables.ECIF_CUST_ATTR.qualifiedName())) {
                    out.put((String) values[table.indexOf("cust_id")],
                            (Canonical.Json) values[table.indexOf("attr_json")]);
                }
            });
        }
        return out;
    }

    private static void collect(Tables.Table wanted, Tables.Table ignored,
                                Map<String, Object[]> into, String keyColumn, String prefix) {
        Generator generator = new Generator(SPEC);
        for (long ordinal = 0; ordinal < 20; ordinal++) {
            generator.customer(ordinal, (table, values) -> {
                if (table.qualifiedName().equals(wanted.qualifiedName())) {
                    into.put(prefix + values[table.indexOf(keyColumn)], values);
                }
            });
        }
    }
}
