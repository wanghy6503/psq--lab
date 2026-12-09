package poc.report;

import poc.infra.Json;
import poc.report.Rollup.RequirementRollup;
import poc.report.Rollup.RequirementState;
import poc.report.Rollup.ScenarioRollup;
import poc.report.Rollup.ScenarioStatus;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** Renders the roll-up into the three artifacts a run of the report command leaves behind. */
public final class ReportWriter {

    /** Everything the renderers need, gathered once so they only format. */
    public record Input(Instant generated, Catalog catalog, Rollup.Result rollup, Decision decision,
                        List<RunResult> results, Optional<Environment.DoctorEvidence> doctor,
                        Optional<Environment.LicenceEvidence> licences, int depth) {

        /** Link prefix that climbs from the report directory back to the project root. */
        public String up() {
            return "../".repeat(depth);
        }
    }

    private ReportWriter() {
    }

    public static void write(Path dir, Input in) {
        writeString(dir.resolve("report.md"), markdown(in));
        writeString(dir.resolve("coverage.csv"), coverageCsv(in));
        Json.writeFile(dir.resolve("decision.json"), decisionJson(in));
    }

    // ------------------------------------------------------------------ decision.json

    static Map<String, Object> decisionJson(Input in) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generated", in.generated().toString());
        out.put("decision", in.decision().verdict().name());
        out.put("reason", in.decision().reason());

        Map<String, Object> counts = new LinkedHashMap<>();
        Map<String, Integer> scenarioCounts = new LinkedHashMap<>();
        in.rollup().statusCounts().forEach((k, v) -> scenarioCounts.put(k.name(), v));
        Map<String, Integer> requirementCounts = new LinkedHashMap<>();
        in.rollup().stateCounts().forEach((k, v) -> requirementCounts.put(k.name(), v));
        counts.put("scenarios", scenarioCounts);
        counts.put("requirements", requirementCounts);
        counts.put("recorded_results", in.results().size());
        out.put("counts", counts);

        List<Map<String, Object>> hard = new ArrayList<>();
        in.decision().hardFailures().forEach(h -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("scenario", h.scenario());
            m.put("run_id", h.runId());
            m.put("result", h.resultPath());
            m.put("failures", h.failures());
            hard.add(m);
        });
        out.put("hard_failures", hard);

        List<Map<String, Object>> blocking = new ArrayList<>();
        in.decision().blocking().forEach(b -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", b.kind());
            m.put("id", b.id());
            m.put("detail", b.detail());
            blocking.add(m);
        });
        out.put("blocking", blocking);

        List<Map<String, Object>> reqs = new ArrayList<>();
        for (RequirementRollup r : in.rollup().requirements()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.requirement().id());
            m.put("name", r.requirement().name());
            m.put("state", r.state().name());
            m.put("state_label", r.state().label());
            m.put("notes", r.notes());
            m.put("scenarios", r.scenarios().stream().map(s -> {
                Map<String, Object> sm = new LinkedHashMap<>();
                sm.put("id", s.spec().id());
                sm.put("status", s.status().name());
                sm.put("evidence_grade", s.evidenceGrade());
                sm.put("max_evidence_grade", s.spec().maxEvidenceGrade());
                sm.put("awaiting_host", s.awaitingHost());
                sm.put("attempts", s.attempts());
                sm.put("result", s.resultPath());
                return sm;
            }).toList());
            reqs.add(m);
        }
        out.put("requirements", reqs);
        return out;
    }

    // ------------------------------------------------------------------ coverage.csv

    static String coverageCsv(Input in) {
        StringBuilder sb = new StringBuilder();
        sb.append(Csv.line(List.of("requirement_id", "requirement_name", "requirement_state", "scenario_id",
                "scenario_title", "category", "priority", "phase", "min_environment", "max_evidence_grade",
                "source", "status", "awaiting_host", "evidence_grade", "attempts", "pass_count",
                "latest_run_attempts", "latest_run_passed", "latest_run_id", "result_path", "reason")));
        for (RequirementRollup r : in.rollup().requirements()) {
            for (ScenarioRollup s : r.scenarios()) {
                sb.append(Csv.line(List.of(
                        r.requirement().id(),
                        r.requirement().name(),
                        r.state().name(),
                        s.spec().id(),
                        s.spec().title(),
                        s.spec().category(),
                        s.spec().priority(),
                        String.valueOf(s.spec().phase()),
                        s.spec().minEnvironment(),
                        s.spec().maxEvidenceGrade(),
                        s.spec().source(),
                        s.status().name(),
                        String.valueOf(s.awaitingHost()),
                        s.evidenceGrade(),
                        String.valueOf(s.attempts()),
                        String.valueOf(s.count(ScenarioStatus.PASS)),
                        String.valueOf(s.latestRunAttempts()),
                        String.valueOf(s.latestRunPassed()),
                        s.latest() == null ? "" : s.latest().runId(),
                        s.resultPath(),
                        oneLine(s.reason()))));
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ report.md

    static String markdown(Input in) {
        StringBuilder m = new StringBuilder();
        Rollup.Result roll = in.rollup();

        m.append("# 社群版 PostgreSQL 導入報告\n\n");
        m.append("產生時間：").append(in.generated()).append("（UTC）\n\n");
        m.append("本報告的每一項判定都來自實際執行留下的證據檔。沒有證據的項目一律列為未完成，不以推論補足。\n\n");

        summary(m, in);
        decision(m, in);
        requirementMatrix(m, roll);
        scenarioDetail(m, in);
        measurements(m, roll);
        limitations(m, in);
        supplyChain(m, in);
        references(m, in);
        gradeNote(m);
        uncatalogued(m, roll);
        return m.toString();
    }

    private static void summary(StringBuilder m, Input in) {
        Rollup.Result roll = in.rollup();
        Map<RequirementState, Integer> states = roll.stateCounts();
        Map<ScenarioStatus, Integer> statuses = roll.statusCounts();

        m.append("## 1. 摘要\n\n");
        m.append("| 項目 | 數量 |\n|---|---|\n");
        m.append("| 需求總數 | ").append(roll.requirements().size()).append(" |\n");
        for (RequirementState s : RequirementState.values()) {
            m.append("| 需求：").append(s.label()).append(" | ").append(states.get(s)).append(" |\n");
        }
        m.append("| 場景總數 | ").append(roll.scenarios().size()).append(" |\n");
        for (ScenarioStatus s : ScenarioStatus.values()) {
            m.append("| 場景：").append(statusLabel(s)).append(" | ").append(statuses.get(s)).append(" |\n");
        }
        m.append("| 已記錄的執行結果 | ").append(in.results().size()).append(" 筆 |\n");
        m.append('\n');
    }

    private static void decision(StringBuilder m, Input in) {
        Decision d = in.decision();
        m.append("## 2. 導入判定與理由\n\n");
        m.append("**判定：").append(d.verdict().name()).append("**\n\n");
        m.append(d.reason()).append("\n\n");

        if (!d.hardFailures().isEmpty()) {
            m.append("### 2.1 硬性安全反例\n\n");
            m.append("以下反例出現在該場景最新一次的判定中，任何一個都一票否決。\n\n");
            m.append("| 場景 | run | 反例 | 證據 |\n|---|---|---|---|\n");
            d.hardFailures().forEach(h -> m.append("| ").append(h.scenario())
                    .append(" | ").append(h.runId())
                    .append(" | ").append(cell(String.join("；", h.failures())))
                    .append(" | `").append(h.resultPath()).append("` |\n"));
            m.append('\n');
        }

        if (d.blocking().isEmpty()) {
            m.append("目前沒有阻擋項。\n\n");
            return;
        }
        Map<String, List<Decision.Blocking>> byKind = new LinkedHashMap<>();
        d.blocking().forEach(b -> byKind.computeIfAbsent(b.kind(), k -> new ArrayList<>()).add(b));
        m.append("### ").append(d.hardFailures().isEmpty() ? "2.1" : "2.2").append(" 阻擋項\n\n");
        m.append("| 類別 | 對象 | 說明 |\n|---|---|---|\n");
        byKind.forEach((kind, list) -> list.forEach(b -> m.append("| ").append(blockingLabel(kind))
                .append(" | ").append(b.id().isEmpty() ? "—" : b.id())
                .append(" | ").append(cell(b.detail())).append(" |\n")));
        m.append('\n');
    }

    private static void requirementMatrix(StringBuilder m, Rollup.Result roll) {
        m.append("## 3. 需求覆蓋矩陣\n\n");
        m.append("| 需求 | 名稱 | 環境 | 狀態 | 場景（狀態） |\n|---|---|---|---|---|\n");
        for (RequirementRollup r : roll.requirements()) {
            String scns = r.scenarios().stream()
                    .map(s -> s.spec().id() + "（" + statusLabel(s.status()) + (s.awaitingHost() ? "，待 HOST" : "") + "）")
                    .reduce((a, b) -> a + "、" + b).orElse("—");
            m.append("| ").append(r.requirement().id())
                    .append(" | ").append(cell(r.requirement().name()))
                    .append(" | ").append(cell(r.requirement().environment()))
                    .append(" | ").append(r.state().label())
                    .append(" | ").append(cell(scns)).append(" |\n");
        }
        m.append('\n');

        List<RequirementRollup> withNotes = roll.requirements().stream().filter(r -> !r.notes().isEmpty()).toList();
        if (!withNotes.isEmpty()) {
            m.append("### 3.1 未完成與待補項目的原因\n\n");
            for (RequirementRollup r : withNotes) {
                m.append("**").append(r.requirement().id()).append(" ").append(r.requirement().name())
                        .append("** — ").append(r.state().label()).append('\n');
                r.notes().forEach(n -> m.append("- ").append(n).append('\n'));
                m.append('\n');
            }
        }

        m.append("### 3.2 各需求的社群版作法與已知限制\n\n");
        for (RequirementRollup r : roll.requirements()) {
            m.append("**").append(r.requirement().id()).append(" ").append(r.requirement().name()).append("**\n\n");
            m.append("- 社群版作法：").append(r.requirement().communityApproach()).append('\n');
            m.append("- 已知缺口或限制：").append(r.requirement().gapOrLimit()).append('\n');
            m.append('\n');
        }
    }

    private static void scenarioDetail(StringBuilder m, Input in) {
        m.append("## 4. 場景明細\n\n");
        m.append("「最新一次 run」是該場景最後一個 run 目錄內的重複次數與其中通過數；「累計」涵蓋所有曾經記錄過的執行，包含開發過程中的失敗。\n\n");
        Map<Integer, List<ScenarioRollup>> byPhase = new TreeMap<>();
        in.rollup().scenarios().forEach(s -> byPhase.computeIfAbsent(s.spec().phase(), k -> new ArrayList<>()).add(s));
        byPhase.forEach((phase, list) -> {
            m.append("### Phase ").append(phase).append("（").append(list.size()).append(" 項）\n\n");
            m.append("| ID | 標題 | 需求 | 優先 | 最低環境 | 證據上限 | 狀態 | 最新一次 run | 累計 | 本次等級 | 證據 |\n");
            m.append("|---|---|---|---|---|---|---|---|---|---|---|\n");
            for (ScenarioRollup s : list) {
                m.append("| ").append(s.spec().id())
                        .append(" | ").append(cell(s.spec().title()))
                        .append(" | ").append(s.spec().requirementId())
                        .append(" | ").append(s.spec().priority())
                        .append(" | ").append(s.spec().minEnvironment())
                        .append(" | ").append(s.spec().maxEvidenceGrade())
                        .append(" | ").append(statusLabel(s.status())).append(s.awaitingHost() ? "（待 HOST）" : "")
                        .append(" | ").append(s.latestRunAttempts() == 0 ? "—"
                                : s.latestRunPassed() + "/" + s.latestRunAttempts() + " 通過")
                        .append(" | ").append(s.attempts() == 0 ? "—" : counts(s))
                        .append(" | ").append(s.evidenceGrade().isEmpty() ? "—" : s.evidenceGrade())
                        .append(" | ").append(s.resultPath().isEmpty() ? "—" : "`" + s.resultPath() + "`")
                        .append(" |\n");
            }
            m.append('\n');
            List<ScenarioRollup> withReason = list.stream()
                    .filter(s -> s.latest() != null && !s.reason().isBlank())
                    .toList();
            if (!withReason.isEmpty()) {
                m.append("判定理由：\n\n");
                withReason.forEach(s -> m.append("- **").append(s.spec().id()).append("** ")
                        .append(statusLabel(s.status())).append(" — ").append(oneLine(s.reason())).append('\n'));
                m.append('\n');
            }
        });
    }

    private static void measurements(StringBuilder m, Rollup.Result roll) {
        List<ScenarioRollup> withMetrics = roll.scenarios().stream()
                .filter(s -> s.latest() != null && !Metrics.flatten(s.latest().metrics()).isEmpty())
                .toList();
        if (withMetrics.isEmpty()) {
            return;
        }
        m.append("## 5. 關鍵量測\n\n");
        m.append("取自各場景最新一次判定的 metrics；完整內容在對應的 result.json。\n\n");
        for (ScenarioRollup s : withMetrics) {
            m.append("**").append(s.spec().id()).append("** — `").append(s.resultPath()).append("`\n\n");
            Metrics.flatten(s.latest().metrics())
                    .forEach((k, v) -> m.append("- ").append(k).append(" = ").append(v).append('\n'));
            m.append('\n');
        }
    }

    private static void limitations(StringBuilder m, Input in) {
        m.append("## 6. BLOCKED 與環境限制\n\n");
        in.doctor().ifPresentOrElse(d -> {
            m.append("環境探測來源：`").append(d.path()).append("`，探測時間 ").append(d.timestamp())
                    .append("，inventory ").append(d.inventory()).append("。\n\n");
            if (!d.facts().isEmpty()) {
                m.append("| 環境事實 | 值 |\n|---|---|\n");
                d.facts().forEach((k, v) -> m.append("| ").append(k).append(" | ").append(cell(v)).append(" |\n"));
                m.append('\n');
            }
            List<Environment.Capability> limits = d.limitations();
            if (limits.isEmpty()) {
                m.append("能力探測全部通過，本機沒有已知的環境限制。\n\n");
            } else {
                m.append("以下能力在本環境不可用。受其影響的場景即使從未執行，也不得以「未測出問題」解讀。\n\n");
                m.append("| 探測項 | 狀態 | 細節 |\n|---|---|---|\n");
                limits.forEach(c -> m.append("| ").append(cell(c.name())).append(" | ").append(c.status())
                        .append(" | ").append(cell(c.detail())).append(" |\n"));
                m.append('\n');
            }
        }, () -> m.append("尚無 doctor 能力探測紀錄，本機的環境限制未經證實。\n\n"));

        List<ScenarioRollup> blocked = in.rollup().scenarios().stream()
                .filter(s -> s.status() == ScenarioStatus.BLOCKED).toList();
        m.append("### 6.1 判定為 BLOCKED 的場景\n\n");
        if (blocked.isEmpty()) {
            m.append("目前沒有判定為 BLOCKED 的場景。\n\n");
        } else {
            m.append("| 場景 | 需求 | 原因 | 證據 |\n|---|---|---|---|\n");
            blocked.forEach(s -> m.append("| ").append(s.spec().id())
                    .append(" | ").append(s.spec().requirementId())
                    .append(" | ").append(cell(oneLine(s.reason())))
                    .append(" | `").append(s.resultPath()).append("` |\n"));
            m.append('\n');
        }

        List<ScenarioRollup> hostOnly = in.rollup().scenarios().stream()
                .filter(s -> "S".equals(s.spec().minEnvironment())).toList();
        if (!hostOnly.isEmpty()) {
            m.append("### 6.2 需要獨立機器才能執行的場景\n\n");
            m.append("這些場景的斷言依賴本機無法提供的能力，在本輪的本機環境中不具備執行條件。\n\n");
            hostOnly.forEach(s -> m.append("- **").append(s.spec().id()).append("** ").append(s.spec().title())
                    .append("（需求 ").append(s.spec().requirementId()).append("，狀態 ")
                    .append(statusLabel(s.status())).append("）\n"));
            m.append('\n');
        }
    }

    private static void supplyChain(StringBuilder m, Input in) {
        m.append("## 7. 授權與 CVE 摘要\n\n");
        in.licences().ifPresentOrElse(l -> {
            m.append("來源：`").append(l.path()).append("`\n\n");
            m.append("| 項目 | 值 |\n|---|---|\n");
            m.append("| 選用元件授權已由實際 LICENSE 檔確認 | ").append(l.componentsConfirmed())
                    .append(" / ").append(l.components()).append(" |\n");
            m.append("| Java 相依（含遞移） | ").append(l.javaDependencies()).append(" |\n");
            m.append("| Java 相依中非 A 級 | ").append(l.javaBlocked()).append(" |\n");
            l.vulnerabilities().forEach((k, v) -> m.append("| ").append(cell(k)).append(" | ").append(v).append(" |\n"));
            m.append("| 閘門阻擋項 | ").append(l.blocking().size()).append(" |\n");
            m.append('\n');
            if (!l.blocking().isEmpty()) {
                m.append("阻擋項：\n\n");
                l.blocking().forEach(b -> m.append("- ").append(b).append('\n'));
                m.append('\n');
            }
        }, () -> m.append("尚無授權閘門報告（`poc licenses check` 未執行過），因此授權與 CVE 狀態未經證實，"
                + "不得視為通過。\n\n"));
    }

    private static void references(StringBuilder m, Input in) {
        String up = in.up();
        m.append("## 8. Oracle 缺口與支援性分析\n\n");
        m.append("以下兩份報告獨立維護，本報告只連結不複製，避免兩邊內容分歧。\n\n");
        m.append("- [docs/oracle-gap.md](").append(up).append("docs/oracle-gap.md)：")
                .append("Oracle 功能逐項對照、缺口程度，以及每項是否有本 POC 場景驗證。\n");
        m.append("- [docs/support-analysis.md](").append(up).append("docs/support-analysis.md)：")
                .append("PostgreSQL 支援年限與各元件的維護風險、社群與商業支援選項、升級與風險監測建議。\n");
        m.append("- [catalog/requirements.csv](").append(up).append("catalog/requirements.csv)、")
                .append("[catalog/scenarios.csv](").append(up).append("catalog/scenarios.csv)：本報告的追溯來源。\n\n");
    }

    private static void gradeNote(StringBuilder m) {
        m.append("## 9. LAB 與 HOST 證據等級的區分\n\n");
        m.append("- **LAB**：在本機容器環境取得的證據。足以證明機制正確（選主會發生、同步確認會擋下寫入、還原的資料一致），"
                + "但引擎資源與其他容器共用、檔案系統與網路行為皆非真實主機，因此不足以支持主機級的 RTO、RPO、"
                + "效能、容量與隔離結論。\n");
        m.append("- **HOST**：在獨立機器取得的證據。\n");
        m.append("- 場景的 `max_evidence_grade` 欄說明其結論最終需要哪一級。標 HOST 的場景即使在本機重複通過，"
                + "仍只記為「機制已驗證、待 HOST」，不計入已完成。\n");
        m.append("- 需要真實 fencing（watchdog）的場景在缺少該能力的環境中一律判定 BLOCKED，"
                + "不以容器停止或 TCP 斷線代替。\n\n");
    }

    private static void uncatalogued(StringBuilder m, Rollup.Result roll) {
        if (roll.uncatalogued().isEmpty()) {
            return;
        }
        m.append("## 10. catalog 之外的執行結果\n\n");
        m.append("以下結果的場景 ID 不在 catalog 中，因此不計入覆蓋率。\n\n");
        m.append("| 場景 | 判定 | run | 證據 |\n|---|---|---|---|\n");
        roll.uncatalogued().forEach(r -> m.append("| ").append(r.scenario())
                .append(" | ").append(r.verdict())
                .append(" | ").append(r.runId())
                .append(" | `").append(r.resultPath()).append("` |\n"));
        m.append('\n');
    }

    // ------------------------------------------------------------------ helpers

    private static String counts(ScenarioRollup s) {
        StringBuilder sb = new StringBuilder();
        s.verdictCounts().forEach((k, v) -> {
            if (!sb.isEmpty()) {
                sb.append("、");
            }
            sb.append(k).append(' ').append(v);
        });
        return sb.toString();
    }

    static String statusLabel(ScenarioStatus s) {
        return switch (s) {
            case NOT_RUN -> "尚未執行";
            case NOT_IMPLEMENTED -> "尚未實作";
            default -> s.name();
        };
    }

    private static String blockingLabel(String kind) {
        return switch (kind) {
            case "hard_failure" -> "硬性安全反例";
            case "scenario_fail" -> "場景未通過";
            case "scenario_blocked" -> "場景 BLOCKED";
            case "scenario_inconclusive" -> "場景無定論";
            case "scenario_skipped" -> "場景已跳過";
            case "not_run" -> "尚未執行";
            case "not_implemented" -> "尚未實作";
            case "awaiting_host" -> "待 HOST 等級證據";
            case "license_gate" -> "授權閘門";
            default -> kind;
        };
    }

    /** Keeps a value inside one table cell: single line, no pipe, bounded length. */
    private static String cell(String value) {
        String s = oneLine(value).replace("|", "\\|");
        return s.length() <= 220 ? s : s.substring(0, 220) + "…";
    }

    private static String oneLine(String value) {
        return value == null ? "" : value.replace('\n', ' ').replace('\r', ' ').strip();
    }

    private static void writeString(Path file, String content) {
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, content.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + file, e);
        }
    }
}
