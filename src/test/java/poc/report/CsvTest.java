package poc.report;

import org.testng.annotations.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class CsvTest {

    @Test
    public void aQuotedFieldKeepsItsCommasNewlinesAndQuotes() {
        List<List<String>> rows = Csv.parse("a,\"b,still b\",c\n\"line1\nline2\",\"say \"\"hi\"\"\",z\n");

        assertThat(rows).hasSize(2);
        assertThat(rows.getFirst()).containsExactly("a", "b,still b", "c");
        assertThat(rows.get(1)).containsExactly("line1\nline2", "say \"hi\"", "z");
    }

    @Test
    public void aTrailingNewlineDoesNotCreateAnEmptyRow() {
        assertThat(Csv.parse("a,b\n")).hasSize(1);
        assertThat(Csv.parse("a,b")).hasSize(1);
        assertThat(Csv.parse("a,b\r\nc,d\r\n")).hasSize(2);
    }

    @Test
    public void emptyFieldsAreKept() {
        assertThat(Csv.parse("a,,c\n").getFirst()).containsExactly("a", "", "c");
        assertThat(Csv.parse(",,\n").getFirst()).containsExactly("", "", "");
    }

    @Test
    public void onlyFieldsThatNeedQuotingGetIt() {
        assertThat(Csv.line(List.of("plain", "has,comma", "has\"quote", "尚未執行")))
                .isEqualTo("plain,\"has,comma\",\"has\"\"quote\",尚未執行\n");
    }

    @Test
    public void whatTheWriterProducesTheParserReadsBack() {
        List<String> values = List.of("F1", "Oracle 14 表 359 欄轉換", "a,b", "say \"hi\"", "多行\n第二行", "");
        assertThat(Csv.parse(Csv.line(values)).getFirst()).containsExactlyElementsOf(values);
    }
}
