# 社群版 PostgreSQL 生產導入可行性 POC — 實作計畫

## 1. Context（為什麼做、要得到什麼）

要評估「社群版 PostgreSQL 能否在生產環境承接 ECIF（客戶基資＋動態屬性）」，重點是 **功能性與非功能性需求的實作完整度**。`../docs/` 既有文件（PRD／SPEC／148 項場景）把重心放在「測試證據平台」，對「生產架構本身是否完整」著墨不足（無連線池、無稽核、無靜態加密對策、無大版本升級、無告警、無分割保留），且選型有兩個已過時的風險（見 §2）。

本計畫重新推導需求，本輪交付三樣東西：

1. **可攜的生產參考架構**：同一組映像＋一份 inventory，就能在本機 Docker 與獨立機器上部署、銷毀、重複執行。
2. **可重複的驗證程式**：每項能力至少一個可執行的核心場景與原始證據，不以文件敘述代替實測。
3. **能力覆蓋／缺口矩陣與導入報告**：逐項回答「社群版怎麼做到、驗證到什麼等級、哪裡是缺口」。

工作目錄 `D:\workspaces\poc\postgresql\claude` 目前為空、非 git repo。`../docs/` 僅作參考輸入，不修改。

**已確認的決策**：(1) psycopg／OpenJDK／Linux 系統套件列為平台層授權例外，Patroni 保留；(2) PG 18.x＋JDK 25 LTS 主測，PG 19 為前瞻軌；(3) 本輪做「架構＋核心場景」，其餘場景待方向確認後再補。

## 2. 已查證的關鍵事實（2026-12-08）

| 事實 | 影響 |
|---|---|
| PostgreSQL 19 於 2026-11-19 才 GA；18 系列已修補 14 個月（≥18.6） | 主測採 18.x 最新 minor |
| Patroni 最新 4.1.5（2026-08-12）相容宣告止於 18.6；PG19 議題 #3760 未結（預設 `max_locks_per_transaction=64` 使鎖表容量減半） | PG19 軌須顯式設 128，並標示為未宣告支援組合 |
| pgBackRest 2026-04-27 宣布停止維護，05-18 由贊助聯盟續命，現行 2.60.1（MIT）；<2.59.3 有弱加密子金鑰問題 | 採用 ≥2.60.1，並演練替代方案 |
| 本機 i7-11800H／64 GB，但 Docker Desktop（WSL2）僅配 6 vCPU／12 GB，已有 11 個容器在跑；各磁碟剩 54–82 GB | 本機只能小拓樸、≤10 萬戶 |
| 本機已有 JDK 25.0.2、Gradle、git、Docker 29.10.1、Compose 5.8.1 | 可直接開工 |

## 3. 授權政策與元件清冊

**三級**：A 允許（PostgreSQL／MIT／BSD／ISC／Apache-2.0／PSF）；B 平台例外（已確認可接受，逐項列冊並說明義務）；C 禁止（GPL／AGPL／SSPL／BUSL／專有）。

**閘門範圍**：C 級阻擋只套用在「我們選用的元件」——獨立服務、PostgreSQL 擴充、Java 相依（含遞移）。基底映像的作業系統套件另行盤點列入 B 級清冊，不觸發阻擋。出現未知授權一律阻擋。

下表中 pgBackRest、Patroni、etcd 的授權與版本已於今日查證；其餘授權欄為既有認知，**在 Gate 0 逐一以實際 artifact 的 LICENSE 檔確認**後才寫入 `versions.lock.yaml`，不符即換元件。

| 角色 | 選用 | 授權 | 級別 |
|---|---|---|---|
| 資料庫 | PostgreSQL 18.x（主）／19.x（前瞻軌） | PostgreSQL | A |
| HA 管理／DCS | Patroni 4.1.x／etcd 3.7.x | MIT／Apache-2.0 | A |
| 備份／PITR | pgBackRest ≥2.60.1；替代演練用 PG 原生增量備份（`pg_basebackup --incremental`＋`pg_combinebackup`） | MIT／PostgreSQL | A |
| 伺服端連線池 | PgBouncer | ISC | A |
| 用戶端 | pgJDBC（多主機入口）、HikariCP、Jackson、Picocli、HdrHistogram、Log4j2 | BSD-2／Apache-2.0／CC0 | A |
| 稽核／密碼政策 | pgaudit、credcheck | PostgreSQL | A |
| 觀測 | Prometheus、Alertmanager、postgres_exporter、pgbouncer_exporter、pgbackrest_exporter；Patroni／etcd 內建 metrics | Apache-2.0／MIT | A |
| Schema 遷移 | Flyway Community | Apache-2.0 | A |
| 供應鏈 | Syft（SBOM）、Trivy（CVE）、CycloneDX Gradle plugin | Apache-2.0 | A |
| 建置／單元測試 | Gradle、TestNG、AssertJ | Apache-2.0 | A |
| 故障注入（僅測試） | docker CLI；netem／iptables 輔助映像（iproute2 為 GPLv2） | — | B（不進生產） |
| Java 執行環境 | Eclipse Temurin 25 LTS | GPLv2＋Classpath Exception | B |
| Patroni 驅動 | psycopg 3（未修改、獨立行程、系統 libpq） | LGPL-3.0 | B |
| 基底映像 | Debian stable＋PGDG 套件 | 系統層 GPL／LGPL | B |

擴充輪才評估：vip-manager（BSD-2）、pg_partman／pg_cron（PostgreSQL）、pg_repack（BSD-3）、Perses 儀表板（Apache-2.0）、Toxiproxy（MIT）。
**明確排除（C）**：HAProxy、keepalived、repmgr、Barman、Grafana／Loki、MinIO、Citus、PostGIS、Consul、Ansible、ora2pg、HammerDB、Liquibase 5、Logback。
**另須注意**：Docker Desktop 對一定規模企業需付費訂閱；可改在既有 WSL `Ubuntu` 發行版內裝 Docker Engine。獨立機器一律用 Linux Docker Engine。

## 4. 生產參考架構（預設：兩站、無第三站仲裁）

```
站點 A（日常寫入）                         站點 B（災難備援）
 pg-a1 ── quorum sync ANY 1 ── pg-a2,a3      pg-b1（standby leader）── cascade ── pg-b2,b3
 每節點：PostgreSQL+Patroni+pgBackRest        Patroni standby cluster（獨立 scope）
 etcd-a1..3（TLS+auth）                       etcd-b1..3
 pgbouncer-a1..3（可開關）                     pgbouncer-b1..3
 repo-a（pgBackRest repo1，TLS server）        repo-b（repo2，異地備份副本）
        └────────── 跨站非同步 WAL ＋ archive 補洞 ──────────┘
 控制節點：poc CLI（Java）、client ledger、Prometheus+Alertmanager（位於被測叢集之外）
```

關鍵設計決策（皆由 inventory／profile 參數化，並由場景驗證）：

- **站內 RPO=0**：`synchronous_mode: quorum`＋`synchronous_mode_strict: true`；兩副本皆失效時寧可停寫。
- **跨站**：非同步＋受控接管，必須先取得舊站隔離證據才可升主；DR 可從 repo 以 `archive-get` 補 WAL。
- **DCS 失效**：`failsafe_mode` 關與開都列為必測，依實測給建議值。
- **Fencing**：獨立機器用 Patroni watchdog；本機無法提供，相關場景標 `BLOCKED`，不以 TCP 斷線充數。
- **備份**：雙 repo、repo 加密、從 standby 備份、非同步 archive；以實際還原演練為準。
- **安全基線**：全鏈路 TLS（client verify-full、複寫、Patroni REST、etcd mTLS、pgBackRest TLS）、SCRAM-SHA-256、`hostssl` only、角色分離（owner 無登入／app 僅 EXECUTE／ro／loader／replicator／monitor／backup）、pgaudit、credcheck。
- **參數基線**：data checksums、`wal_compression`／`default_toast_compression` 用 lz4、依 inventory 記憶體換算緩衝區、逾時三件組（statement／lock／idle-in-transaction）、`max_slot_wal_keep_size`。

資料模型沿用既有文件主幹（四張基資表關聯式、動態屬性每客戶一列 JSONB、receipt／audit 同交易、CAS 版本），修正四點：

- `ecif` schema 固定欄位改用**原生型別**（smallint／integer／bigint＋範圍 CHECK）作生產候選；`numeric(p,0)` 只留在 `compat` landing。
- JSONB 形狀新增 **slim-map**（僅存值，metadata 移至 audit）與 envelope-map、型別化關聯表比較。待驗證的假設：envelope 每屬性帶四個欄位，平均 27.6 個屬性的文件可能越過約 2 KB 的 TOAST 門檻而使每次更新重寫整份；實際是否越過取決於壓縮率，以量測結果為準。
- audit／receipt／event **按月宣告式分割**，以 detach＋drop 做保留期；request_id 用 UUIDv7。
- 量測 HOT update 比例（JSONB 欄有 GIN／expression 索引時無法 HOT）與 fillfactor 效果。

## 5. 能力覆蓋矩陣與本輪核心場景（67 項）

L＝本機可驗證機制；S＝需獨立機器才能下結論。場景 ID 沿用 `../docs/scenario-catalog.csv`，標「新」者為本計畫新增。落地為 `catalog/requirements.csv`＋`catalog/scenarios.csv`。

| # | 需求 | 社群版作法 | 本輪核心場景 | 環境 |
|---|---|---|---|---|
| F1 | Oracle 14 表 359 欄轉換 | Flyway DDL；compat＋ecif 兩層 | SCH-01、02、03、06 | L |
| F2 | 動態屬性 CRUD、反查、空值語意、非法輸入 | JSONB＋受控 SECURITY DEFINER API | JBN-01、04、07、09、11、15 | L |
| F3 | 索引、模型比較、中文排序／罕字／外字 | B-tree／GIN／expression、ICU collation | IDX-01、03、MDL-02、I18N-01（新） | L |
| F4 | 原子性、冪等、UNKNOWN 交易、同戶併發 | receipt＋audit 同交易＋CAS＋client ledger | TXN-01、02、03、JBN-12 | L |
| F5 | 歷史資料分割與保留 | 宣告式分割 | PART-01（新） | L |
| F6 | 可重現資料、全量核對、基準重置 | 決定性產生器＋COPY | DAT-01、03、08 | L／S（規模） |
| N1 | 站內自動 failover、RPO=0、RTO、舊主重回 | Patroni＋etcd＋quorum sync | HA-03、05、06、09 | L 機制／S 主機級 |
| N2 | DCS 失效與分割下的寫入安全 | lease、failsafe；watchdog fencing | NET-01、04、05、07 | L 機制／**S** fencing |
| N3 | 異地備援、受控接管、回切 | standby cluster | DR-02、03、05、08 | L 機制／S |
| N4 | 還原、PITR、損壞負測、備份加密、替代工具 | pgBackRest 雙 repo | REC-01、03、04、ENC-01（新）、BKP-01（新） | L／S（規模） |
| N5 | 連線選主、pool 復原、讀己之寫、連線池、連線耗盡 | pgJDBC 多主機＋HikariCP＋PgBouncer | CLI-01、02、06、POOL-01（新）、RES-04 | L |
| N6 | 安全：TLS、最小權限、機密不外洩、稽核、密碼政策 | TLS／SCRAM／角色分離／pgaudit／credcheck | SEC-01、02、05、AUD-01（新）、PWD-01（新） | L |
| N7 | **靜態加密（社群版無 TDE）** | 缺口；替代：磁碟層 LUKS＋備份加密＋欄位級 pgcrypto | ENC-02（新）＋缺口說明 | L 部分／S |
| N8 | 指標與告警 | Prometheus／Alertmanager；規則單元測試＋故障時實際觸發 | OBS-01、ALR-01（新） | L |
| N9 | 維運：滾動重啟／switchover、小版本升級、參數變更 | Patroni 程序 | OPS-01、02、03 | L |
| N10 | **大版本升級** | `pg_upgrade` 於還原 clone 演練 18→19 | UPG-01（新） | L |
| N11 | 資源耗盡與完整性巡檢 | 磁碟滿、archive 失效；checksums／amcheck／`pgbackrest verify` | RES-01、05、INT-01（新） | L 部分／S |
| N12 | 效能代價與穩定性 | pgbench 基準＋ECIF 混合負載；single／async／sync 對照；2 小時縮短版 soak | PERF-02、SOAK-mini（新） | L 僅量測／**S** 下結論 |
| N13 | 可攜、可重複 | inventory＋離線 bundle＋多主機預演 | PORT-01、02（新） | L→S |
| N14 | 授權、供應鏈、PG19 相容 | 版本鎖、SBOM 授權閘門、CVE 掃描、19 相容 Gate | VER-01、04、VER-07（新）、VER-08（新） | L |

另交付兩份報告內容（不寫程式）：**Oracle 功能對照缺口表**（TDE、RAC、Data Guard、RMAN、Flashback、AWR、Resource Manager、Hints 等逐項列社群版對應或缺口）與**支援性分析**（大版本 5 年 EOL、pgBackRest 維護風險、社群支援與商業支援選項）。

## 6. 可攜性與重複執行設計

- **一組映像，身分全由 inventory 注入**：節點名稱、位址、站點、資源上限、資料路徑、Docker context 都在 `inventory/*.yaml`；Patroni 以原生 `PATRONI_*` 環境變數取得節點身分，共用設定烘進映像，動態設定由 CLI 寫入 DCS。映像以建置參數切換 PG 大版本。
- **控制面是 Java CLI（`poc`），一律在 harness 容器內執行**：Windows 主機上的 JVM 解析不到 `pg-a1` 這類容器名稱，也連不到 bridge 位址，所以 harness 容器掛在 `client`＋`mgmt` 網路上，用真實節點名稱連 JDBC 多主機、Patroni REST 與 etcd，憑證 SAN 與生產一致。本機掛入 Docker socket，獨立機器用 SSH context；兩種模式走同一條程式路徑。主機端只留一行的啟動包裝（`poc.cmd`／`poc`）。這個容器是測試控制節點，不屬於生產元件。
- **Ledger 與 run 證據寫在具名 volume**（避免經 Docker Desktop 檔案共享做 fsync 而失真），run 結束後匯出到 `out/`。
- **靜態 compose 檔＋每節點 env 檔**：`infra/compose/*.yaml` 不含環境差異，CLI 依 inventory 產生 env 檔。本機用具名 bridge 網路（site-a／site-b／wan／mgmt）；獨立機器用主機位址。
- **避開 Windows 陷阱**：`.gitattributes` 強制 LF；憑證與金鑰在容器內產生並存於具名 volume；設定檔烘進映像而非由 NTFS 掛載；可攜交付用的 harness 映像在容器內建置。
- **故障注入走 adapter**：`DockerFaultInjector`（kill／pause／stop／network disconnect／輔助容器進目標 netns 做 netem、iptables）本輪實作；`HostFaultInjector`（SSH、電源／hypervisor）先定介面，獨立機器到位時補上。每個故障先落地 undo 記錄，`poc recover` 可在 CLI 異常終止後清除。
- **離線搬移**：`poc bundle export` 產出映像 tar、harness 映像、inventory 範本與 checksums；目標機器只需 Docker Engine。
- **多主機路徑預演**：以 docker-in-docker 模擬 2 台「主機」，走一次 context、憑證分發、位址宣告流程。
- **可重複**：`cluster destroy → up → dataset load → suite` 連跑 3 次判定一致才算通過。

## 7. 資源分級 profile

| Profile | 拓樸 | 資料規模 | 需求 | 可支持的結論 |
|---|---|---|---|---|
| `local-min`（本輪預設） | A：3 PG＋3 etcd；B：2 PG＋1 etcd；1 repo；精簡監控 | 1k、10 萬戶 | 現況 6 vCPU／12 GB（常駐約 7 GB） | 功能正確性與各項「機制」 |
| `local-full` | 3＋3 PG、3＋3 etcd、2 repo、PgBouncer、完整監控 | ≤50 萬戶 | `.wslconfig` 需調到約 32 GB／12 vCPU（由你決定，本計畫不主動更動） | 完整拓樸流程，仍屬 LAB 等級 |
| `standalone-full` | 6 DB 主機＋2×3 etcd＋2 repo＋控制／監控主機 | 100 萬–500 萬戶、72h | 獨立機器 | 主機級 HA、fencing、效能、容量 |

站點 B 在 `local-min` 配 2 個 PG，是為了讓接管後仍能滿足站內 quorum strict 同步（1 主＋1 同步副本）；只有 1 個節點時 strict 模式會擋下所有寫入，DR-05／08 無法通過。B 的 etcd 單成員僅限 LAB。

常駐約 7 GB 的估算**不含**還原驗證實例、升級演練 clone、PG19 相容叢集、dind 多主機預演，也不含你機器上另外 11 個容器。因此 `poc doctor` 與每個 suite 開跑前都檢查引擎可用記憶體；上述四類步驟一律在主叢集停止後單獨執行，不與主叢集並存。

所有結果帶 `evidence_grade`（LAB／HOST）；LAB 結果不得支持主機級 HA 或效能容量結論。Gate 0 實測 WSL2 核心是否支援 netem 與 watchdog，不支援者對應場景標 `BLOCKED`。

## 8. 驗證程式（相對既有文件大幅精簡）

- **單一 Gradle 專案**（Kotlin DSL、JDK 25），以 package 分界：`cli`、`inventory`、`infra`、`db`、`datagen`、`workload`、`ledger`、`fault`、`scenario`、`report`。
- **場景是 Java 類別**，實作同一個 `Scenario` 介面（prepare／execute／verify／cleanup），以靜態登錄表掛上 ID、最低環境與對應需求；不做 YAML DSL 直譯器。`catalog/scenarios.csv` 是清單與追溯的唯一來源，單元測試檢查每個本輪 ID 都有實作。
- **Client ledger**：控制節點上的 append-only JSONL（intent 先落盤→送出→ACK 落盤），run 結束計算 SHA-256。ACK 遺失＝ledger 已確認集合 − 資料庫 receipt／audit 核對通過集合。
- **負載**：虛擬執行緒的 open-loop 排程＋HdrHistogram；另用 pgbench 自訂腳本取得與 harness 無關的基準。
- **判定**：PASS／FAIL／BLOCKED／INCONCLUSIVE／SKIPPED；硬性安全反例（ACK 遺失、雙寫、重複效果、部分提交）一票否決；沿用「不得虛構結果、缺證據不算通過」。
- **報告**：每 run 一份 `result.json`＋原始證據；`poc report` 產出繁體中文 Markdown、CSV 與覆蓋矩陣。
- 程式與設定檔的註解一律自我說明，不引用外部文件、章節或編號。

## 9. 專案結構

```
.gitattributes  .gitignore  README.md
settings.gradle.kts  build.gradle.kts  gradle/libs.versions.toml  gradlew(.bat)
versions.lock.yaml            # 映像與套件的精確版本、digest、授權
licenses/policy.yaml          # A／B／C 清單
inventory/                    # local-min.yaml、local-full.yaml、standalone-example.yaml
infra/images/                 # pg-node、repo、pgbouncer、tools（憑證與 netfault）、harness
infra/compose/                # pg-node.yaml、etcd.yaml、repo.yaml、pgbouncer.yaml、monitoring.yaml
infra/patroni/                # 共用 patroni.yml、DCS 動態設定範本
infra/monitoring/             # prometheus.yml、rules/*.yml、rules 測試、alertmanager.yml
db/migration/                 # V*.sql：roles、compat、ecif、poc、API functions、partitions、index profiles
catalog/                      # requirements.csv、scenarios.csv、schema-mapping.csv（加目標型別欄）
profiles/                     # scale、workload、policy
src/main/java/poc/...         # 見 §8
src/test/java/poc/...         # 純邏輯單元測試
runbooks/                     # 由實際執行過的命令整理
out/                          # 產物（gitignore）：env 檔、runs、reports、bundles
```

## 10. 實作階段與 Exit Check

**Phase 0 — 骨架與 Gate 0**（VER-01、04、07）
建立：`git init` 後開 `feature/poc-foundation` 分支（不自動 commit）、`.gitattributes`、Gradle 骨架與 `libs.versions.toml`、`versions.lock.yaml`、`licenses/policy.yaml`、五個映像的 Dockerfile＋entrypoint、主機端啟動包裝 `poc.cmd`／`poc`、`inventory/local-min.yaml`、CLI 子命令 `doctor`／`images build`／`licenses check`。
Exit：`poc doctor` 在 harness 容器內通過，並記錄可用記憶體與核心能力探測（netem、iptables、watchdog）；映像以鎖定版本建置成功並寫回 digest；每個選用元件的授權已由實際 LICENSE 檔確認；SBOM＋授權報告 C 級為零；Trivy 無未處置的高風險 CVE。

**Phase 1 — 站點 A HA 叢集＋備份＋監控可一鍵起落**（HA-03、REC-01、SEC-01、OBS-01）
建立：`infra/compose/*.yaml`、`infra/patroni/*`、`infra/monitoring/*`、tools 映像的憑證腳本；CLI `certs issue`／`cluster up|status|configure|down|destroy`／`backup full|restore-check`；最小 ledger 與 `DockerFaultInjector`（kill、stop）。
Exit（全自動，皆由 harness 容器經 `client` 網路以節點名稱連線）：etcd 三成員 TLS＋auth 健康；Patroni 1 leader＋2 quorum 同步候選；kill primary 後自動選主且 ledger ACK 遺失為 0；full backup 還原到隔離實例並核對資料；錯 CA／明文連線被拒；Prometheus 取得全部 target 且規則單元測試通過；`destroy → up` 連續 3 次結果一致。

**Phase 2 — Schema、API、資料與功能性場景**（SCH、DAT、JBN、IDX、MDL、I18N、TXN、PART、SEC-02）
Flyway migration（14 表 compat＋ecif 原生型別＋poc 輔助表＋API function＋分割＋索引 profile）、決定性資料產生器（1k 人工 oracle、10 萬戶）、COPY 載入與全量核對。
Exit：10 萬戶 load-to-ready；相同 seed 於不同 worker 數產生相同語意 hash；功能場景全部有判定與證據。

**Phase 3 — 負載、ledger 與本地 HA／網路故障**（CLI、POOL、HA、NET、RES）
open-loop driver、完整 ledger 核對、RTO／RPO 計算、PgBouncer、其餘故障動作。
Exit：HA 場景每項至少 5 次重複，strict 模式 ACK 遺失為 0；所有故障皆有 undo 且 `poc recover` 驗證通過。

**Phase 4 — DR、還原、維運、安全**（DR、REC-03／04、ENC、BKP、OPS、UPG、AUD、PWD、ALR、INT、VER-08）
站點 B standby cluster、`poc dr takeover|failback`（強制要求隔離證據）、PITR、repo 加密、替代備份工具演練、PG19 映像與相容 Gate。
Exit：DR 接管後站點 B 以 1 主＋1 同步副本通過同步 canary 才開放寫入，回切走通且全程無交疊寫入；PITR 精確到標記交易；18→19 升級演練成功；告警在對應故障中實際觸發；runbook 由實跑命令產生。

**Phase 5 — 基準、報告與可攜交付**（PERF-02、SOAK-mini、SEC-05、PORT-01／02）
pgbench＋ECIF 混合負載（10 萬戶，僅量測）、同步代價；`poc report`（覆蓋矩陣、Oracle 缺口表、支援性分析、導入判定）、`poc bundle export`、dind 多主機預演、`standalone-example.yaml` 與機器規格建議、獨立機器專屬場景的執行清單。
Exit：§5 每列皆有場景判定或明確 `BLOCKED` 理由；bundle 可在乾淨引擎載入並通過 `doctor`；報告清楚區分 LAB 與待 HOST 驗證項目。

## 11. 相對既有文件的調整

| 類型 | 項目 |
|---|---|
| **保留** | ECIF 資料模型主幹；Patroni＋etcd＋pgBackRest＋pgJDBC＋HikariCP＋Prometheus；站內 quorum strict、跨站 async standby cluster；receipt／冪等／audit 同交易契約；client 端獨立證據；決定性合成資料與五級規模（改為 profile）；判定原則與授權 SBOM 閘門；場景 ID 體系 |
| **修改** | 主測 PG 19.0＋JDK 27 → PG 18.x＋JDK 25 LTS；9 模組＋YAML DSL → 單專案＋程式化場景；固定欄位 numeric 主案 → 原生型別主案；單一 JSONB 形狀 → 增 slim-map；audit／receipt／event 一般表 → 按月分割；failsafe 僅測「關」為 P0 → 開關皆必測；單 repo → 雙 repo＋加密；fault lease 常駐程序 → adapter＋undo 記錄；HTML 報告 → Markdown／CSV；500 萬戶／72h → 獨立機器 profile |
| **移除／延後** | Oracle 同場比較（無環境，列為報告缺口）；`native-3` 無管理器對照；資料表驅動的動態建索引；Testcontainers、Micrometer；Webhook 三表僅保留 landing |
| **新增** | 能力覆蓋矩陣、Oracle 缺口表、支援性分析；PgBouncer；pgaudit；密碼政策；靜態加密缺口對策；分割與保留；大版本升級演練；告警規則與觸發驗證；CVE 掃描；完整性巡檢；備份工具存續風險與替代演練；中文排序／罕字／外字；HOT／TOAST 分析；離線 bundle；多主機預演；生產參數與規格建議 |

## 12. 預設假設與後續輪次

**預設假設（核准計畫即視為同意）**：兩站、無第三站仲裁（有第三站時可改單一延伸叢集自動切換，本輪僅文件化）；目標拓樸 3＋3、本機預設 `local-min`；獨立機器以容器部署（設定檔與封裝方式無關，日後改 RPM 可沿用）；資料全為合成、不連 Oracle；不修改 `../docs`；不建立 PR、不自動 commit；不主動更動 `.wslconfig`。

**擴充輪（方向確認後）**：既有 148 項中其餘本機可執行場景（約 70 項）、CDC 就緒、Hibernate smoke、pg_partman／pg_repack、Perses 儀表板、離線 HTML 報告。
**獨立機器輪**：主機級故障與 fencing（HA-04、NET-02／10／11、DR-06／07）、vip-manager、五級規模與飽和曲線（DAT-10、PERF-01／03／05／06）、72h soak 與 chaos、資源壓力（RES-02／03）。程式不變，只換 inventory 並補 `HostFaultInjector`。

## 13. 驗證方式（端到端）

```
./gradlew build                                   # 單元測試＋授權閘門
poc doctor --inventory inventory/local-min.yaml   # 工具鏈、資源、核心能力
poc images build && poc licenses check
poc certs issue && poc cluster up && poc cluster status
poc db migrate && poc dataset generate --scale 100k && poc dataset load && poc dataset verify
poc run --suite functional|local-ha|dr|recovery|security|ops|perf-lab
poc report                                        # 覆蓋矩陣＋導入判定
poc cluster destroy --confirm                     # 之後重跑上述流程共 3 次，判定須一致
poc bundle export                                 # 於 dind 多主機預演載入並通過 doctor
```

整體完成條件：§5 的 67 項核心場景都有判定與證據等級；授權清冊 C 級為零；所有故障注入皆已清除；同一套程式僅更換 inventory 即可在獨立機器執行。
