# Oracle 功能對照缺口表

本表逐項比對 Oracle Database 既有能力與社群版 PostgreSQL 18 的對應作法，供 ECIF 導入決策使用。

**判定規則**

- 「社群版作法」只採用授權 A 級的元件（PostgreSQL／MIT／BSD／ISC／Apache-2.0）。GPL、AGPL、SSPL、BUSL 與專有授權的元件一律不得作為解法，即使技術上可行，也在本表中視為不存在。
- 缺口程度分三級：
  - **無缺口**：社群版有語意等價或更強的內建能力，遷移時只需改寫語法。
  - **部分**：核心用途可被覆蓋，但在自動化程度、整合度或涵蓋範圍上明顯較弱，需要額外自建工作。
  - **缺口**：社群版沒有對等能力；只能以性質不同的替代組合逼近，且替代組合本身帶有新的限制。
- 「場景」欄為 `catalog/scenarios.csv` 中實際會執行並留下證據的場景 ID。標示「無」者代表本輪不驗證，其結論僅為文件判讀。
- 本 POC 沒有可用的 Oracle 環境，因此全表為規格與行為層面的對照，不含同場實測比較。這一點本身即為報告的限制。

---

## 1. 總覽

| # | Oracle 能力 | 缺口程度 | 本 POC 場景 |
|---|---|---|---|
| 1 | TDE（透明資料加密） | 缺口 | ENC-01、ENC-02 |
| 2 | RAC（多節點共用儲存叢集） | 缺口 | HA-03、HA-05、HA-06、HA-09 |
| 3 | Data Guard／Active Data Guard | 部分 | DR-02、DR-03、DR-05、DR-08、NET-07、CLI-06 |
| 4 | RMAN | 部分 | REC-01、REC-03、REC-04、ENC-01、BKP-01、INT-01 |
| 5 | Flashback Query／Table | 缺口 | 無 |
| 6 | Flashback Database | 部分 | REC-03 |
| 7 | AWR／ASH | 缺口 | OBS-01（僅指標面） |
| 8 | Resource Manager | 缺口 | RES-01、RES-04 |
| 9 | Hints／SQL Plan Management | 缺口 | IDX-01、IDX-03 |
| 10 | Partitioning 自動化 | 部分 | PART-01 |
| 11 | Audit Vault／Unified Auditing | 部分 | AUD-01、SEC-05 |
| 12 | VPD／Label Security | 部分 | SEC-02 |
| 13 | Database Vault | 部分 | SEC-02、AUD-01 |
| 14 | GoldenGate | 部分 | 無 |
| 15 | Scheduler（DBMS_SCHEDULER） | 部分 | PART-01 |
| 16 | PL/SQL 套件生態 | 部分 | SEC-02、JBN-01、TXN-01 |
| 17 | Sequence／Identity 差異 | 無缺口 | SCH-01、SCH-02 |
| 18 | 空字串＝NULL 語意 | 缺口 | SCH-03、JBN-11 |
| 19 | NLS／日期語意 | 部分 | SCH-03、I18N-01 |

---

## 2. 逐項說明

### 1. TDE（透明資料加密）— 缺口

**社群版作法**：無內建對應能力。替代組合為三層：作業系統區塊裝置層的 LUKS 加密、pgBackRest 的 repository 加密（`repo-cipher-type`）、以及用 pgcrypto（PostgreSQL 授權，核心 contrib）對個別欄位加密。

**影響與替代方案**：三者皆不等價於 TDE，且各有不同的防護邊界。LUKS 只防實體竊取，裝置一旦掛載就對作業系統完全透明，任何能讀取檔案的程序都看得到明文。pgcrypto 可以真正保護欄位內容，但金鑰的產生、保管與輪替完全由應用層負責，資料庫不提供金鑰管理；而且加密後的欄位無法使用一般 B-tree 索引做範圍查詢與排序，等值查詢也只有在使用確定性加密時才成立。未加密欄位的明文仍會出現在資料檔與 WAL 中。實務上的建議是：把三層都做上，並明確接受「社群版無法提供 Oracle TDE 等級的全庫透明保護」這個結論，不要用其中任何一層冒充 TDE。

**場景**：ENC-01 驗證 repository 加密與金鑰強度檢查；ENC-02 驗證 pgcrypto 的索引限制、資料檔與 WAL 的明文殘留，以及 LUKS 在獨立機器上的行為（本機判定 BLOCKED）。

---

### 2. RAC — 缺口

**社群版作法**：無共用儲存的多節點寫入架構。對應作法是 Patroni（MIT）＋etcd（Apache-2.0）的 shared-nothing 主從叢集：單一 primary 接受寫入，副本以串流複寫跟上，故障時由 DCS 仲裁選出新 primary。

**影響與替代方案**：這是架構層級的差異，不是功能缺漏。RAC 的賣點是多節點同時寫入與近乎零的節點故障切換時間；社群版的對應品是「寫入仍然只有一個節點」加上「切換需要故障偵測時間」。若原系統依賴 RAC 做寫入水平擴展，遷移後必須改以垂直擴展或應用層分片處理，這是導入規劃中最需要事先確認的一點。若原系統只是把 RAC 當高可用手段，Patroni 叢集可以承接，但 RTO 從秒級變成數十秒級。另須注意：真正的隔離（fencing）需要 watchdog 硬體支援，本機 Docker 環境無法提供。

**場景**：HA-03（自動選主與 RTO）、HA-05（同步候選調整）、HA-06（strict 模式停寫）、HA-09（舊主重回與防腦裂）。

---

### 3. Data Guard／Active Data Guard — 部分

**社群版作法**：內建串流複寫搭配 Patroni 的 standby cluster。站內使用 `synchronous_mode: quorum` 加 `synchronous_mode_strict: true` 取得 RPO=0；跨站為非同步，站點 B 以獨立 scope 的 standby cluster 接收。副本可讀，等同 Active Data Guard 的開放唯讀用途。WAL 缺口可從 pgBackRest repository 以 `archive-get` 補齊。

**影響與替代方案**：讀寫分離與同步／非同步選擇這兩項核心能力都有。差距在自動化與保護機制：Data Guard Broker 提供的受控切換、自動腦裂防護與 Fast-Start Failover，在社群版必須自行實作。本 POC 的設計是「跨站接管一律要求先取得舊站隔離證據才允許升主」，也就是把 Oracle 由產品提供的保護改成由程序與人工決策點提供。另外，Active Data Guard 的 Automatic Block Repair 沒有對應品。

**場景**：DR-02（來源切換）、DR-03（缺隔離證據時拒絕升主）、DR-05（受控接管與同步 canary）、DR-08（回切無交疊寫入）、NET-07（WAN 中斷下站內獨立性）、CLI-06（讀己之寫與副本延遲）。

---

### 4. RMAN — 部分

**社群版作法**：pgBackRest（MIT）提供全量／差異／增量備份、PITR、多 repository、壓縮、加密與 `verify` 完整性檢查。替代路徑為 PostgreSQL 內建的 `pg_basebackup --incremental` 加 `pg_combinebackup`（PostgreSQL 授權）。

**影響與替代方案**：備份與還原的核心能力相當完整，實務上 pgBackRest 的多 repository 與區塊增量在某些面向甚至比 RMAN 設定起來直接。真正的差距有三點。其一是生態整合：RMAN 與 Oracle 的資料字典、Data Guard、Flashback 是同一套產品的一部分，pgBackRest 是外部工具，catalog 與資料庫狀態的一致性要自己確保。其二是維護風險：pgBackRest 在 2026 年曾短暫宣布停止維護，雖已由贊助聯盟恢復資金，但單一維護者的結構風險未解除，因此本 POC 要求同時演練內建替代路徑（詳見支援性分析報告）。其三是內建替代路徑本身能力有限：`pg_basebackup --incremental` 沒有內建加密、沒有保留期管理、沒有 `verify`，只能作為緊急備援而非長期方案。

**場景**：REC-01（還原與全量核對）、REC-03（PITR 精確停點）、REC-04（損壞與錯誤金鑰負測）、ENC-01（repository 加密）、BKP-01（原生增量備份替代路徑）、INT-01（三層完整性巡檢）。

---

### 5. Flashback Query／Table — 缺口

**社群版作法**：無對應能力。PostgreSQL 的 MVCC 舊版本在 vacuum 後即被回收，沒有 undo 表空間可供回溯查詢，也沒有 `AS OF TIMESTAMP` 語法或 `FLASHBACK TABLE`。

**影響與替代方案**：這是日常維運上最容易被低估的缺口。Oracle 使用者習慣用 Flashback Query 快速確認「十分鐘前這筆資料長什麼樣」，或用 Flashback Table 救回誤刪的一張表，這兩件事在社群版都必須走完整的 PITR 流程：從備份還原一份隔離實例、recover 到目標時點、再把資料撈回來。對一張表的誤刪來說，這是數十分鐘到數小時的作業，而非數秒。替代方案是在應用層自建：本 POC 的 audit 表與 receipt 表在同一交易內記錄每次變更，因此業務層級的「某時點的值」可以從 audit 鏈重建，但這只涵蓋經由受控 API 的變更，不涵蓋任意 DDL 或直接 SQL。遷移前應盤點現有系統對 Flashback 的依賴程度。

**場景**：無。本輪不驗證（audit 鏈重建屬 TXN-01 的附帶能力，但未以 Flashback 等價性為驗收目標）。

---

### 6. Flashback Database — 部分

**社群版作法**：以 PITR 達成，即從備份還原後 recover 到指定時點或指定交易。

**影響與替代方案**：結果可達成（把資料庫退回某個時點），但手段完全不同。Flashback Database 使用 flashback log 原地回捲，通常數分鐘內完成；PITR 需要完整還原再重放 WAL，耗時與資料量及重放距離成正比。對於「升級失敗要退回」這類場景，Oracle 可以用 Flashback 當作快速的回退按鈕，社群版則必須事先規劃還原視窗。本 POC 的大版本升級演練（UPG-01）即以此為前提：`pg_upgrade --link` 模式失敗無法回退，必須先有可用備份。

**場景**：REC-03（PITR 精確停在標記交易）。

---

### 7. AWR／ASH — 缺口

**社群版作法**：無內建的歷史效能儲存庫與取樣機制。可用的材料是核心提供的累計統計檢視（`pg_stat_*` 系列）、`pg_stat_statements`（contrib，PostgreSQL 授權）提供的語句層級統計，以及 `pg_stat_activity` 的即時 session 狀態；歷史化與取樣必須自建。

**影響與替代方案**：這是日常調校能力上最實質的落差。AWR 自動保存快照、ASH 以一秒一次取樣 session 等待事件，兩者合起來讓「上週二下午三點為什麼慢」成為可回答的問題。社群版沒有任何內建機制保存這段歷史：`pg_stat_*` 是自開機以來的累計值，重置後資訊即消失；`pg_stat_activity` 只有當下。替代方案是把指標抓進 Prometheus 做時序保存（本 POC 的作法），加上自建的 `pg_stat_activity` 取樣寫入歷史表。但要說清楚：Prometheus 保存的是聚合指標，不是逐 session 的等待事件剖面，因此可以回答「那時候連線數與延遲如何」，不能回答「那時候每個 session 卡在哪個等待事件」。生態中有專門的 ASH 類擴充，但本輪未納入，若要引進必須先通過 Gate 0 的授權確認。

**場景**：OBS-01（指標覆蓋與 counter 重置語意）僅涵蓋指標面，不涵蓋 session 等待事件剖面。

---

### 8. Resource Manager — 缺口

**社群版作法**：無對應能力。只能以逾時與連線上限近似：`statement_timeout`、`lock_timeout`、`idle_in_transaction_session_timeout` 三件組，加上 `max_connections` 與角色層級的 `CONNECTION LIMIT`。

**影響與替代方案**：社群版無法對 CPU、I/O 或記憶體做配額分配，也沒有 consumer group 的概念，因此「保證批次作業不會吃掉線上交易的資源」這件事在資料庫層做不到。可行的替代是在資料庫之外做隔離：把批次負載導到唯讀副本、以 PgBouncer（ISC）限制各使用者的 pool 大小、以容器或 cgroup 限制整個資料庫實例的資源上限。這些手段的粒度都比 Resource Manager 粗，無法在單一實例內做細緻的優先級配置。若現有系統依賴 Resource Manager 做線上與批次的混跑隔離，遷移時需要架構調整而非參數調整。

**場景**：RES-01（磁碟與 WAL 空間耗盡）、RES-04（連線耗盡與管理通道保留）。兩者驗證的是逾時與上限的近似作法，不是資源配額。

---

### 9. Hints／SQL Plan Management — 缺口

**社群版作法**：核心不支援語句層級的 optimizer hint，也沒有 SQL Plan Baseline 的對應機制。可用手段是 session 層級的 planner GUC（如 `enable_seqscan`）、索引設計、`ANALYZE` 與統計目標調整、以及必要時改寫查詢。

**影響與替代方案**：兩件事要分開看。Hints 的缺席在設計良好的系統中影響有限，社群的立場是計畫問題應該修正統計或索引而非固定計畫；但在遷移情境下，Oracle 端原本靠 hint 壓住的查詢在 PostgreSQL 上需要逐一重新調校，這是遷移工作量的一部分而非一次性設定。SQL Plan Management 的缺席影響更實質：社群版沒有機制保證「這個語句在升級後仍然使用同一個計畫」，因此大版本升級或統計重算後出現計畫劣化，只能事後發現與處理，無法事前凍結。本 POC 的升級演練（UPG-01）要求升級後重建統計並執行功能性 smoke，即是為了讓計畫變動盡早暴露。生態中有提供 hint 功能的擴充，但其授權級別須先經 Gate 0 以實際 LICENSE 檔確認，本輪不納入。

**場景**：IDX-01（索引 profile 對照與計畫判定）、IDX-03（expression 索引與計畫使用證明）。

---

### 10. Partitioning 自動化 — 部分

**社群版作法**：核心的宣告式分割（RANGE／LIST／HASH）功能完整，支援 partition pruning、分割層級索引、`ATTACH`／`DETACH PARTITION`，`DETACH CONCURRENTLY` 可降低鎖影響。

**影響與替代方案**：分割本身無缺口，缺的是自動維護。Oracle 的 INTERVAL partitioning 會在寫入落到未來區間時自動建立分割；社群版不會，寫入會直接失敗（或落入預設分割造成資料錯置）。因此「每月建立下個月的分割」必須由外部排程負責，漏建就是生產事故。本 POC 由控制節點排程建立未來分割，並以 PART-01 刻意測試缺分割時的失敗行為。生態中有專門的分割維護擴充（PostgreSQL 授權），列在擴充輪評估，本輪不納入。保留期以 `DETACH` 後 `DROP` 執行，語意與 Oracle 的 drop partition 相當。

**場景**：PART-01（分割裁剪、缺分割時的失敗、保留期清理、detach 鎖等待）。

---

### 11. Audit Vault／Unified Auditing — 部分

**社群版作法**：pgaudit（PostgreSQL 授權）提供語句與物件層級的稽核，涵蓋 DDL、角色變更與受控函式的寫入操作。本 POC 另在 `ecif` schema 內以 audit 表記錄業務層級變更，與業務寫入同一交易。

**影響與替代方案**：稽核事件的產生這一側相當完整，pgaudit 的涵蓋面接近 Unified Auditing。真正的缺口在儲存與保護：Unified Auditing 把稽核紀錄寫進資料庫內受保護的稽核表，Audit Vault 再把紀錄集中到獨立設備並防止 DBA 竄改。pgaudit 只把紀錄寫進伺服器日誌檔，任何有檔案系統權限的人都能修改或刪除，資料庫本身不提供不可否認性。因此若有法遵上的稽核保全要求，必須在資料庫之外補上：日誌即時外送到獨立且 DBA 無權限的收集端，並在該端做完整性保護。本 POC 的 AUD-01 會明確記錄這個缺口，而非假設 pgaudit 已經滿足需求。另一個差異是效能：pgaudit 在高頻寫入下的日誌量相當可觀，需要納入容量規劃。

**場景**：AUD-01（稽核涵蓋率、竄改嘗試、日誌敏感資料掃描）、SEC-05（機密不外洩掃描）。

---

### 12. VPD／Label Security — 部分

**社群版作法**：核心的 Row Level Security（RLS）提供列級存取控制，可依 session 使用者或自訂條件過濾可見列。本 POC 採用的是另一條路線：所有寫入經由 `SECURITY DEFINER` 函式，應用角色只有 `EXECUTE` 權限，對業務表無直接讀寫權。

**影響與替代方案**：RLS 在機制上足以涵蓋 VPD 的主要用途（依使用者自動過濾列），語法與設定方式不同但能力相當。缺口在 Label Security：Oracle 提供的是一套現成的分級標籤模型（標籤定義、層級、區間、群組與自動比對），社群版沒有對應品，必須自行設計標籤欄位與 RLS policy 來實作，等於把產品功能變成應用設計工作。另一個實務差異是 RLS 的除錯與效能：policy 會併入查詢條件，複雜的 policy 可能影響計畫選擇，需要逐案驗證。

**場景**：SEC-02（角色分離、受控 API 權限、search_path 劫持防護）。本輪驗證的是函式層的最小權限路線，未驗證 RLS policy 本身。

---

### 13. Database Vault — 部分

**社群版作法**：無對應產品。可組合的手段是角色分離（owner 無登入權、app 僅 `EXECUTE`、ro／loader／replicator／monitor／backup 各自獨立）、`SECURITY DEFINER` 函式封裝、`REVOKE` 掉 PUBLIC 的預設權限，以及 pgaudit 記錄特權操作。

**影響與替代方案**：Database Vault 的核心價值是「限制 DBA」：即使握有 superuser 權限，也無法讀取受保護的業務資料。社群版做不到這件事。PostgreSQL 的 superuser 可以繞過所有權限檢查、關閉 RLS、修改函式定義、讀取任何資料檔，沒有任何資料庫內的機制能阻止。替代方案只能是組織與流程層面的：嚴格限制 superuser 帳號的發放、以 `pg_read_all_stats` 等內建的細分角色取代 superuser 給維運人員、把特權操作的稽核送到 DBA 無權限的收集端讓事後可查。也就是說，社群版能做到「事後查得到」，做不到「事前擋得住」。這是法遵審查時需要明確揭露的差異。

**場景**：SEC-02（角色分離有效性與函式 owner 非 superuser）、AUD-01（特權操作留痕）。

---

### 14. GoldenGate — 部分

**社群版作法**：核心內建的邏輯複寫（logical replication，以 `pgoutput` 為輸出外掛）提供表層級的異動擷取與套用，支援跨大版本複寫。對外部系統的 CDC 可由讀取複寫協定的工具承接，Apache-2.0 授權的方案存在於生態中。

**影響與替代方案**：同構（PostgreSQL 到 PostgreSQL）的複寫需求，內建邏輯複寫可以承接，而且是零停機大版本升級的主要路徑。缺口在異構與治理：GoldenGate 的賣點是跨資料庫廠牌的雙向複寫、衝突偵測與解決、以及完整的監控與重啟管理，這些在社群版都沒有內建對應品。內建邏輯複寫的已知限制也要列清楚：DDL 不會自動複寫、序列值不會複寫、大型交易的套用延遲明顯、雙向複寫需要自行處理迴圈與衝突。若遷移過程需要與 Oracle 並行雙寫，這條路需要額外的工具與大量自建邏輯。

**場景**：無。CDC 就緒列為擴充輪，本輪不驗證。

---

### 15. Scheduler（DBMS_SCHEDULER）— 部分

**社群版作法**：核心無內建排程器。本輪由控制節點的外部排程負責週期作業（建立未來分割、執行保留期清理、觸發備份）。生態中有資料庫內排程擴充（PostgreSQL 授權），列在擴充輪評估。

**影響與替代方案**：功能可被外部排程取代，但有兩個實務差異需要注意。其一是故障模式改變：DBMS_SCHEDULER 的作業隨資料庫一起切換，failover 後仍在新 primary 上執行；外部排程不知道誰是 primary，必須自行處理「只在 primary 上執行」的判斷，否則副本上也會跑一次或根本沒跑。其二是可見性：Oracle 的排程作業狀態在資料庫內可查，外部排程的執行紀錄散落在排程系統裡，稽核時要跨系統拼湊。本 POC 把分割建立排程納入 PART-01 的前置條件，即是為了讓這個相依性顯性化。

**場景**：PART-01（未來分割建立排程與缺分割時的失敗行為）。

---

### 16. PL/SQL 套件生態 — 部分

**社群版作法**：PL/pgSQL 提供等價的程序式語言能力（變數、迴圈、例外處理、游標），語法差異明顯但表達能力相當。核心另提供 PL/Perl、PL/Python、PL/Tcl 等語言外掛。

**影響與替代方案**：語言本身無缺口，缺的是 Oracle 內建套件的生態。`DBMS_OUTPUT`、`UTL_FILE`、`DBMS_LOB`、`DBMS_SQL`、`UTL_HTTP`、`DBMS_CRYPTO` 等在 PostgreSQL 沒有同名對應，各自需要不同的替換方式（`RAISE NOTICE`、`COPY`、大物件介面、動態 SQL、外部呼叫、pgcrypto），遷移時是逐段改寫而非機械轉換。此外 PostgreSQL 沒有 package 的概念，只有 schema 與函式，package 層級的變數與初始化區塊需要重新設計。兩個語意陷阱特別值得點名：PL/pgSQL 的函式預設在呼叫端交易內執行，沒有 autonomous transaction（Oracle 的 `PRAGMA AUTONOMOUS_TRANSACTION`）；以及例外處理區塊會建立 subtransaction，在迴圈中大量使用會有可觀的成本。

**場景**：SEC-02（SECURITY DEFINER 函式與 search_path）、JBN-01（受控 API 的交易語意）、TXN-01（跨表原子性與全或全無）。

---

### 17. Sequence／Identity 差異 — 無缺口

**社群版作法**：`SEQUENCE` 物件與 `GENERATED {ALWAYS|BY DEFAULT} AS IDENTITY` 欄位，兩者皆為標準 SQL 語法，功能涵蓋 Oracle 的對應品。本 POC 的來源 schema 中有 2 個 identity-only 的差異項，已列入逐欄轉換清單。

**影響與替代方案**：能力相當，但有三個行為細節在遷移時會咬人。其一，序列值在交易回捲後不會歸還，兩邊皆然，但 PostgreSQL 的 cache 設定會讓每個 session 預先取走一段，造成的跳號幅度可能比 Oracle 預期大。其二，序列值不會被邏輯複寫同步，站點切換後需要人工推進，這在 DR 演練中必須涵蓋。其三，`GENERATED ALWAYS` 在 PostgreSQL 會真正拒絕明值寫入，若來源資料載入時需要保留原始識別碼，必須用 `OVERRIDING SYSTEM VALUE` 或改用 `BY DEFAULT`。本 POC 的 compat landing 層即以此為前提設計。

**場景**：SCH-01（359 欄逐欄轉換覆蓋率，含 identity 差異記錄）、SCH-02（數值精度與原生型別邊界）。

---

### 18. 空字串＝NULL 語意 — 缺口

**社群版作法**：PostgreSQL 嚴格區分空字串與 NULL，兩者是不同的值，無法也不應透過設定變更。

**影響與替代方案**：這是整份對照表中最無法由資料庫層解決、也最容易在上線後才爆發的差異。Oracle 把長度為零的 `VARCHAR2` 視同 NULL，因此 Oracle 應用程式中 `WHERE col IS NULL` 同時涵蓋了「沒有值」與「空字串」兩種情況；搬到 PostgreSQL 之後，原本寫入空字串的資料會變成一個不等於 NULL 的真實值，所有依賴 `IS NULL` 的查詢都會漏掉這批資料，而且不會報錯。遷移時必須做三件事：在載入階段明確決定每個欄位的空字串如何處置（轉為 NULL，或保留為空字串），把這個決定寫成逐欄的政策而非全域規則；盤點應用程式中所有 `IS NULL` 與空字串比較的位置並逐一修正；在 JSONB 層另外定義 SQL NULL、JSON null、key missing、空字串四種狀態的真值表，因為 JSONB 讓這個問題多出兩個維度。本 POC 以 JBN-11 專門驗證這張真值表。

**場景**：SCH-03（字串語意與空字串往返）、JBN-11（空值四態真值表）。

---

### 19. NLS／日期語意 — 部分

**社群版作法**：以 `lc_collate`／`lc_ctype` 與 ICU collation 處理排序與字元分類，以 `DateStyle`、`TimeZone` 與 `IntervalStyle` 處理日期時間的輸入輸出格式。資料庫編碼固定為 UTF-8。

**影響與替代方案**：能力大致對應，但模型不同，需要逐項確認。排序方面，PostgreSQL 的 collation 由作業系統的 locale 函式庫或 ICU 提供，不像 Oracle 的 NLS 參數那樣內建於資料庫；好處是 ICU 的中文排序規則明確可控，代價是 collation 版本變更（作業系統升級或 ICU 升級）會使既有索引的排序假設失效，必須納入升級檢查並在必要時重建索引。日期方面，兩個差異特別需要注意：Oracle 的 `DATE` 型別含時分秒，PostgreSQL 的 `date` 不含，對應的是 `timestamp`，逐欄對照時容易錯配；以及 Oracle 的 `TO_DATE`／`TO_CHAR` 格式模型與 PostgreSQL 的 `to_date`／`to_char` 雖然同名但格式字串的行為有差異，需要逐一驗證而非假設相容。字型與罕字顯示不屬於資料庫責任：資料庫只保證碼位與位元組往返無損，能否正確顯示取決於用戶端。

**場景**：SCH-03（中文、罕字、組合字元與長度語意）、I18N-01（ICU 排序、外字往返、collation 版本檢查）。

---

## 3. 本表的限制

- 全表為規格對照，不含 Oracle 與 PostgreSQL 的同場實測。本 POC 無可用的 Oracle 環境，因此任何「效能相當」或「行為一致」的敘述都僅止於規格判讀，不得當作實測結論引用。
- 標示「無」場景的三項（Flashback Query／Table、GoldenGate、以及 AWR／ASH 的 session 剖面部分）在本輪完全不驗證，其缺口判定來自文件而非執行證據。
- 授權 A 級的限制排除了生態中部分技術上可行的方案。若日後放寬授權政策，第 7、9、15 項的缺口程度可能改變；第 1、5、8、13、18 項的判定不會因授權政策而改變，因為那是核心能力的缺席。
