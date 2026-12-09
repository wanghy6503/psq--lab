package poc.scenario.impl;

import poc.infra.Docker;
import poc.infra.Images;
import poc.infra.Proc;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.time.Duration;
import java.util.List;

/**
 * A primary cut off from every DCS member must be fenced before a standby is promoted. The proof
 * requires a hardware or kernel watchdog that resets the host when Patroni stops feeding it; a
 * dropped TCP connection is not an acceptable substitute, because a stalled process would not be
 * stopped by it. On engines without a watchdog device the scenario is therefore BLOCKED.
 */
public final class DcsIsolationFencing implements Scenario {

    private Verdict verdict;

    @Override
    public void execute(ScenarioContext ctx) {
        Proc.Result probe = Docker.local().run(Duration.ofSeconds(60),
                List.of("run", "--rm", "--privileged", Images.TOOLS, "sh", "-c", "ls -l /dev/watchdog*"));
        ctx.evidence("watchdog-probe.txt", probe.out() + probe.err());
        ctx.metric("watchdog_device_present", probe.ok());
        if (!probe.ok()) {
            verdict = Verdict.blocked("no watchdog device on this Docker engine; fencing of an isolated primary can only be "
                    + "demonstrated on hosts with a watchdog (inventory evidence grade HOST)");
            return;
        }
        verdict = Verdict.blocked("a watchdog device exists, but containers on a shared engine cannot be reset individually; "
                + "run this scenario on dedicated hosts");
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return verdict;
    }
}
