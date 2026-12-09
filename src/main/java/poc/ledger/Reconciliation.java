package poc.ledger;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Compares what the client ledger says with what the database contains.
 * <ul>
 *   <li>lost: acknowledged by the database but absent from it (a durability violation)</li>
 *   <li>unknown_committed / unknown_absent: how outcomes that were unknowable at the client resolved</li>
 *   <li>error_present: reported as failed yet present (the client mis-classified an outcome)</li>
 *   <li>phantom: present in the database without any intent in the ledger</li>
 * </ul>
 */
public record Reconciliation(int intents, int acked, Set<String> lost, int unknownCommitted, int unknownAbsent,
                             int errorPresent, int phantom) {

    public static Reconciliation of(Ledger.Summary s, Set<String> inDatabase) {
        Set<String> lost = new HashSet<>(s.acked());
        lost.removeAll(inDatabase);
        int unknownCommitted = (int) s.unknown().stream().filter(inDatabase::contains).count();
        int errorPresent = (int) s.errors().stream().filter(inDatabase::contains).count();
        int phantom = (int) inDatabase.stream().filter(id -> !s.intents().contains(id)).count();
        return new Reconciliation(s.intents().size(), s.acked().size(), lost, unknownCommitted,
                s.unknown().size() - unknownCommitted, errorPresent, phantom);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("intents", intents);
        m.put("acked", acked);
        m.put("ack_lost", lost.size());
        m.put("unknown_committed", unknownCommitted);
        m.put("unknown_absent", unknownAbsent);
        m.put("error_present", errorPresent);
        m.put("phantom", phantom);
        return m;
    }
}
