package poc.scenario.impl;

import poc.infra.Docker;
import poc.infra.Doctor;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.util.Map;

/**
 * Runs the doctor from inside the harness and requires a definite conclusion for each kernel
 * capability (supported or not), the tool chain to be present and enough engine memory for the
 * inventory. A missing capability is not a failure here: it makes the scenarios that need it BLOCKED.
 */
public final class EnvironmentBaseline implements Scenario {

    private final Checks checks = new Checks();

    @Override
    public void execute(ScenarioContext ctx) {
        Doctor d = new Doctor(Docker.local(), ctx.inventory());
        Map<String, Object> facts = d.run();
        ctx.evidenceJson("doctor.json", facts);
        checks.expect(facts.get("self_container") != null, "doctor ran inside the harness container");
        for (String cap : new String[]{"netem", "iptables", "watchdog"}) {
            var c = d.checks().stream().filter(x -> x.name().equals("kernel capability: " + cap)).findFirst();
            c.ifPresent(x -> ctx.metric(cap, x.status()));
            checks.expect(c.isPresent() && (c.get().status().equals("SUPPORTED") || c.get().status().equals("UNSUPPORTED")),
                    cap + " capability concluded: " + c.map(Doctor.Check::status).orElse("missing"));
        }
        d.checks().stream().filter(c -> !c.name().startsWith("kernel capability")).forEach(c ->
                checks.expect(!c.status().equals("FAIL"), c.name() + ": " + c.status() + " (" + c.detail() + ")"));
        ctx.metric("engine_mem_available_mb", facts.get("engine_mem_available_mb"));
        ctx.metric("engine_cpus", facts.get("engine_cpus"));
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }
}
