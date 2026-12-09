package poc.report;

import poc.report.Rollup.ScenarioRollup;

import java.util.ArrayList;
import java.util.List;

/**
 * The adoption verdict.
 *
 * <p>Only a safety counter-example standing in the newest evidence can produce NO_GO: an
 * acknowledged write lost, two writable primaries, an effect applied twice, a partially committed
 * transaction. Everything else that is unproven - a scenario never run, one blocked by the
 * environment, a pass whose grade is below what its conclusion needs, a licence the gate rejected -
 * makes the answer INCONCLUSIVE. Missing evidence is never read as a pass, so GO requires that
 * nothing at all is outstanding.
 */
public record Decision(Verdict verdict, String reason, List<Blocking> blocking, List<HardFailure> hardFailures) {

    public enum Verdict { GO, INCONCLUSIVE, NO_GO }

    public record Blocking(String kind, String id, String detail) {
    }

    public record HardFailure(String scenario, String runId, String resultPath, List<String> failures) {
    }

    public static Decision of(Rollup.Result rollup, List<String> licenceBlocking) {
        List<HardFailure> hard = new ArrayList<>();
        List<Blocking> blocking = new ArrayList<>();

        for (ScenarioRollup s : rollup.scenarios()) {
            String id = s.spec().id();
            if (!s.hardFailures().isEmpty()) {
                hard.add(new HardFailure(id, s.latest().runId(), s.resultPath(), s.hardFailures()));
                blocking.add(new Blocking("hard_failure", id, String.join("; ", s.hardFailures())));
                continue;
            }
            switch (s.status()) {
                case FAIL -> blocking.add(new Blocking("scenario_fail", id, brief(s.reason())));
                case BLOCKED -> blocking.add(new Blocking("scenario_blocked", id, brief(s.reason())));
                case INCONCLUSIVE -> blocking.add(new Blocking("scenario_inconclusive", id, brief(s.reason())));
                case SKIPPED -> blocking.add(new Blocking("scenario_skipped", id, brief(s.reason())));
                case NOT_RUN -> blocking.add(new Blocking("not_run", id, "已實作但尚未執行，缺證據"));
                case NOT_IMPLEMENTED -> blocking.add(new Blocking("not_implemented", id, "catalog 已列入但尚未實作，缺證據"));
                case PASS -> {
                    if (s.awaitingHost()) {
                        blocking.add(new Blocking("awaiting_host", id,
                                "以 " + s.evidenceGrade() + " 等級通過，結論需要 HOST 等級證據"));
                    }
                }
            }
        }
        licenceBlocking.forEach(b -> blocking.add(new Blocking("license_gate", "", b)));

        if (!hard.isEmpty()) {
            return new Decision(Verdict.NO_GO,
                    "最新證據中存在 " + hard.size() + " 個硬性安全反例，任何一個都足以否決導入。",
                    List.copyOf(blocking), List.copyOf(hard));
        }
        if (!blocking.isEmpty()) {
            return new Decision(Verdict.INCONCLUSIVE,
                    "沒有硬性安全反例，但仍有 " + blocking.size() + " 項未完成或證據等級不足，因此不得給出 GO。",
                    List.copyOf(blocking), List.of());
        }
        return new Decision(Verdict.GO,
                "每個 catalog 場景都有最新一次通過的判定，證據等級符合各自要求，授權閘門無阻擋項。",
                List.of(), List.of());
    }

    private static String brief(String reason) {
        if (reason == null || reason.isBlank()) {
            return "（未記錄原因）";
        }
        String s = reason.strip().replace('\n', ' ');
        return s.length() <= 200 ? s : s.substring(0, 200) + "…";
    }
}
