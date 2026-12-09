package poc.cli;

import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import poc.infra.Cluster;
import poc.infra.DisasterRecovery;
import poc.infra.Json;

import java.nio.file.Path;
import java.util.concurrent.Callable;

/** Cross-site disaster recovery: fencing evidence and controlled takeover. */
@Command(name = "dr", description = "Cross-site disaster recovery.",
        subcommands = {DrCmd.Fence.class, DrCmd.Takeover.class})
final class DrCmd {

    abstract static class Base implements Callable<Integer> {
        @CommandLine.Spec
        CommandLine.Model.CommandSpec spec;

        Main root() {
            return (Main) spec.parent().parent().userObject();
        }

        DisasterRecovery dr(Cluster c) {
            return new DisasterRecovery(c, root().homeRef(), Main::log);
        }
    }

    @Command(name = "fence", description = "Stop every node of a site and record fencing evidence.")
    static final class Fence extends Base {
        @Option(names = "--site", required = true)
        String site;
        @Option(names = "--confirm", required = true, description = "Required: the whole site stops.")
        boolean confirm;

        @Override
        public Integer call() {
            Cluster c = root().cluster();
            c.prepareEngine();
            System.out.println(dr(c).fence(site));
            return 0;
        }
    }

    @Command(name = "takeover", description = "Promote a standby site; refused without valid fencing evidence for the site it replicates from.")
    static final class Takeover extends Base {
        @Option(names = "--site", required = true, description = "Standby site to promote.")
        String site;
        @Option(names = "--evidence", description = "Fencing evidence file written by `poc dr fence`.")
        Path evidence;

        @Override
        public Integer call() {
            Cluster c = root().cluster();
            c.prepareEngine();
            try {
                System.out.println(Json.write(dr(c).takeover(site, evidence)));
                return 0;
            } catch (DisasterRecovery.TakeoverRefused e) {
                Main.log("takeover REFUSED: " + e.getMessage());
                return 3;
            }
        }
    }
}
