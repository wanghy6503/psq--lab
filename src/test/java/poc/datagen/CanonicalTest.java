package poc.datagen;

import org.testng.annotations.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The canonical form has to be the one the database produces, down to the character. */
public class CanonicalTest {

    @Test
    public void numbersLoseTrailingZerosAndHaveOneSpellingForZero() {
        assertThat(Canonical.number(new BigDecimal("12.5000"))).isEqualTo("12.5");
        assertThat(Canonical.number(new BigDecimal("0.00"))).isEqualTo("0");
        assertThat(Canonical.number(new BigDecimal("-0.0"))).isEqualTo("0");
        assertThat(Canonical.number(new BigDecimal("1E+3"))).isEqualTo("1000");
        assertThat(Canonical.number(new BigDecimal("99999999.99"))).isEqualTo("99999999.99");
    }

    @Test
    public void stringsEscapeOnlyWhatJsonRequires() {
        assertThat(Canonical.string("a\"b\\c\n\t\u0001é𠀋"))
                .isEqualTo("\"a\\\"b\\\\c\\n\\t\\u0001é𠀋\"");
        assertThat(Canonical.string("")).isEqualTo("\"\"");
    }

    @Test
    public void objectKeysAreOrderedByTheirBytes() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("b", 1L);
        fields.put("a", new BigDecimal("2.500"));
        fields.put("Z", null);
        assertThat(Canonical.object(fields)).isEqualTo("{\"Z\":null,\"a\":2.5,\"b\":1}");
    }

    @Test
    public void momentsAreWrittenInUtcWithoutUnnecessaryPrecision() {
        assertThat(Canonical.timestamp(Instant.parse("2026-12-01T00:00:00Z")))
                .isEqualTo("2026-12-01T00:00:00+00:00");
        assertThat(Canonical.timestamp(Instant.parse("2026-12-01T01:02:03.456789Z")))
                .isEqualTo("2026-12-01T01:02:03.456789+00:00");
        assertThat(Canonical.timestamp(Instant.parse("2026-12-01T01:02:03.450000Z")))
                .isEqualTo("2026-12-01T01:02:03.45+00:00");
    }

    @Test
    public void aRowIsItsColumnsNamedAndOrdered() {
        Tables.Table t = Tables.CUSTOMER_REGISTRY;
        String row = Canonical.row(t, new Object[]{"P:T000000001", "P", "T000000001", null, 2L});
        assertThat(row).isEqualTo(
                "{\"attr_version\":2,\"company_id\":null,\"cust_id\":\"P:T000000001\","
                + "\"cust_kind\":\"P\",\"person_id\":\"T000000001\"}");
    }

    @Test
    public void textIsOrderedByItsBytesNotByItsCharacters() {
        assertThat(Canonical.byteOrder().compare("C:T0000001", "P:T000000001")).isNegative();
        assertThat(Canonical.byteOrder().compare("a", "ab")).isNegative();
        assertThat(Canonical.byteOrder().compare("A", "a")).isNegative();
        assertThat(Canonical.byteOrder().compare("王", "A")).isPositive();
    }
}
