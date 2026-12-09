package poc.scenario.impl;

import poc.infra.Docker;
import poc.infra.Proc;
import poc.scenario.Checks;
import poc.scenario.Scenario;
import poc.scenario.ScenarioContext;
import poc.scenario.Verdict;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The password policy rejects weak passwords with an understandable reason, also for superusers,
 * refuses reuse, accepts a compliant password, stores only SCRAM verifiers, and no authentication
 * rule accepts a weaker method than SCRAM. The probe role is temporary.
 */
public final class PasswordPolicy implements Scenario {

    static final String ROLE = "pwd_probe";
    static final String VALID = "Kq7mWz2Lp9Xv";

    private final Checks checks = new Checks();
    private Docker docker;
    private String leader;

    @Override
    public void prepare(ScenarioContext ctx) {
        String site = ctx.primarySite();
        ctx.cluster().waitHealthy(site, Duration.ofMinutes(2));
        leader = ctx.cluster().patroni(site).leaderName();
        docker = ctx.cluster().docker(ctx.inventory().node(leader));
        sql("drop role if exists " + ROLE);
    }

    private Proc.Result sql(String statement) {
        return docker.psql(leader, "postgres", statement);
    }

    @Override
    public void execute(ScenarioContext ctx) {
        ctx.evidence("policy-settings.txt", sql("select name || '=' || setting from pg_settings where name like 'credcheck.%' order by 1").out());
        Map<String, String> attempts = new LinkedHashMap<>();
        attempts.put("too short", "Ab1short");
        attempts.put("no digit", "Abcdefghijklmn");
        attempts.put("digits only", "123456789012");
        attempts.put("contains the role name", ROLE + "Abc12345");
        Map<String, String> outcomes = new LinkedHashMap<>();
        attempts.forEach((why, pw) -> {
            Proc.Result r = sql("create role " + ROLE + " login password '" + pw + "'");
            outcomes.put(why, r.ok() ? "accepted" : r.err().strip());
            checks.expect(!r.ok() && r.err().contains("ERROR"), "password rejected: " + why + " (" + r.err().strip() + ")");
            sql("drop role if exists " + ROLE);
        });
        Proc.Result ok = sql("create role " + ROLE + " login password '" + VALID + "'");
        outcomes.put("compliant", ok.ok() ? "accepted" : ok.err().strip());
        checks.expect(ok.ok(), "a compliant password is accepted");
        Proc.Result reuse = sql("alter role " + ROLE + " password '" + VALID + "'");
        outcomes.put("reuse", reuse.ok() ? "accepted" : reuse.err().strip());
        checks.expect(!reuse.ok() && reuse.err().contains("reuse"), "the same password cannot be set again");
        ctx.evidenceJson("attempts.json", outcomes);

        String verifier = sql("select left(rolpassword, 14) from pg_authid where rolname = '" + ROLE + "'").outTrim();
        checks.expect("SCRAM-SHA-256$".equals(verifier), "stored verifier is SCRAM-SHA-256");
        String nonScram = sql("select count(*) from pg_authid where rolpassword is not null and rolpassword not like 'SCRAM-SHA-256$%'").outTrim();
        checks.expect("0".equals(nonScram), "no role stores a non-SCRAM password (" + nonScram + ")");
        checks.expect("scram-sha-256".equals(sql("show password_encryption").outTrim()), "password_encryption is scram-sha-256");
        String weakRules = sql("select count(*) from pg_hba_file_rules where auth_method in ('md5', 'password', 'trust')").outTrim();
        ctx.evidence("pg_hba_file_rules.txt", sql("select line_number || ' ' || type || ' ' || array_to_string(database, ',') || ' ' "
                + "|| array_to_string(user_name, ',') || ' ' || coalesce(address, '') || ' ' || auth_method from pg_hba_file_rules").out());
        checks.expect("0".equals(weakRules), "no authentication rule allows md5, clear-text password or trust (" + weakRules + ")");
    }

    @Override
    public Verdict verify(ScenarioContext ctx) {
        return Verdict.of(checks);
    }

    @Override
    public void cleanup(ScenarioContext ctx) {
        if (docker != null) {
            sql("drop role if exists " + ROLE);
        }
    }
}
