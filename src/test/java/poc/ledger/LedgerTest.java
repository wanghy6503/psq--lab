package poc.ledger;

import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

public class LedgerTest {

    @Test
    public void reconciliationFindsLostAcknowledgementsAndResolvesUnknowns() throws Exception {
        Path f = Files.createTempDirectory("ledger").resolve("l.jsonl");
        try (Ledger l = new Ledger(f)) {
            for (String op : new String[]{"a", "b", "c", "d", "e"}) {
                l.intent(op, Map.of("writer", "t"));
            }
            l.outcome("a", Ledger.Outcome.ACK, null);
            l.outcome("b", Ledger.Outcome.ACK, null);
            l.outcome("c", Ledger.Outcome.UNKNOWN, "08006");
            l.outcome("d", Ledger.Outcome.ERROR, "25006");
            // "e" never got an outcome: the client died after sending it.
        }
        assertThat(f.resolveSibling("l.jsonl.sha256")).content().startsWith(Ledger.sha256(f));

        Ledger.Summary s = Ledger.read(f);
        assertThat(s.pending()).containsExactly("e");

        Reconciliation r = Reconciliation.of(s, Set.of("a", "c", "z"));
        assertThat(r.lost()).containsExactly("b");
        assertThat(r.unknownCommitted()).isEqualTo(1);
        assertThat(r.unknownAbsent()).isZero();
        assertThat(r.errorPresent()).isZero();
        assertThat(r.phantom()).isEqualTo(1);
    }
}
