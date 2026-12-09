package poc.scenario;

import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The scenario catalog is the single list of scenarios for this round; implementations may only
 * use ids that exist there. Ids without an implementation show up as NOT_IMPLEMENTED in reports.
 */
public class CatalogConsistencyTest {

    static Set<String> catalogIds() throws Exception {
        Path csv = Path.of(System.getProperty("poc.home", ".")).resolve("catalog/scenarios.csv");
        List<String> lines = Files.readAllLines(csv);
        Set<String> ids = new LinkedHashSet<>();
        for (String l : lines.subList(1, lines.size())) {
            if (!l.isBlank() && Character.isLetter(l.charAt(0))) {
                ids.add(l.substring(0, l.indexOf(',')));
            }
        }
        return ids;
    }

    @Test
    public void catalogListsSixtySevenUniqueIds() throws Exception {
        assertThat(catalogIds()).hasSize(67);
    }

    @Test
    public void everyImplementationBelongsToTheCatalog() throws Exception {
        assertThat(catalogIds()).containsAll(ScenarioRegistry.all().keySet());
    }
}
