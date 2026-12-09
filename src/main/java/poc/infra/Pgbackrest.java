package poc.infra;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** pgBackRest commands executed on a repository host. */
public final class Pgbackrest {

    private final Docker docker;
    private final String repoHost;
    private final String stanza;

    public Pgbackrest(Docker docker, String repoHost, String stanza) {
        this.docker = docker;
        this.repoHost = repoHost;
        this.stanza = stanza;
    }

    public Proc.Result cmd(Duration timeout, String... args) {
        List<String> cmd = new ArrayList<>(List.of("pgbackrest", "--stanza=" + stanza));
        cmd.addAll(Arrays.asList(args));
        return docker.exec(repoHost, timeout, null, List.of(), cmd.toArray(String[]::new));
    }

    public Proc.Result info() {
        return cmd(Duration.ofSeconds(60), "--output=json", "info");
    }

    public JsonNode infoJson() {
        return Json.parse(info().check().out()).get(0);
    }

    public Proc.Result stanzaCreate() {
        return cmd(Duration.ofMinutes(2), "stanza-create");
    }

    public Proc.Result check() {
        return cmd(Duration.ofMinutes(3), "check");
    }

    public Proc.Result backup(String type) {
        return cmd(Duration.ofMinutes(30), "--type=" + type, "backup");
    }

    public Proc.Result verify() {
        return cmd(Duration.ofMinutes(30), "verify");
    }
}
