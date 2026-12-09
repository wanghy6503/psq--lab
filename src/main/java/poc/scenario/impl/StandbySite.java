package poc.scenario.impl;

import poc.inventory.Inventory;
import poc.scenario.ScenarioContext;

import java.time.Duration;
import java.util.List;

/** Brings the disaster-recovery site up when a scenario needs it and it is not running yet. */
final class StandbySite {

    private StandbySite() {
    }

    static void ensure(ScenarioContext ctx, String site) {
        Inventory inv = ctx.inventory();
        boolean running = inv.nodes(site, "pg").stream()
                .allMatch(n -> "running".equals(ctx.cluster().docker(n).state(n.name())));
        if (!running) {
            ctx.log("deploying standby site " + site);
            ctx.cluster().up(List.of(site));
        }
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(6));
    }
}
