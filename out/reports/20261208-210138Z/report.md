# 社群版 PostgreSQL 導入報告

產生時間：2026-12-08T21:01:38.349864534Z（UTC）

本報告的每一項判定都來自實際執行留下的證據檔。沒有證據的項目一律列為未完成，不以推論補足。

## 1. 摘要

| 項目 | 數量 |
|---|---|
| 需求總數 | 20 |
| 需求：未通過 | 0 |
| 需求：未完成 | 12 |
| 需求：機制已驗證、待 HOST | 2 |
| 需求：LAB 已驗證 | 6 |
| 場景總數 | 67 |
| 場景：PASS | 47 |
| 場景：FAIL | 0 |
| 場景：BLOCKED | 1 |
| 場景：INCONCLUSIVE | 0 |
| 場景：SKIPPED | 0 |
| 場景：尚未執行 | 0 |
| 場景：尚未實作 | 19 |
| 已記錄的執行結果 | 153 筆 |

## 2. 導入判定與理由

**判定：INCONCLUSIVE**

沒有硬性安全反例，但仍有 23 項未完成或證據等級不足，因此不得給出 GO。

### 2.1 阻擋項

| 類別 | 對象 | 說明 |
|---|---|---|
| 待 HOST 等級證據 | HA-03 | 以 LAB 等級通過，結論需要 HOST 等級證據 |
| 待 HOST 等級證據 | DAT-03 | 以 LAB 等級通過，結論需要 HOST 等級證據 |
| 待 HOST 等級證據 | HA-09 | 以 LAB 等級通過，結論需要 HOST 等級證據 |
| 尚未實作 | CLI-02 | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | POOL-01 | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | NET-07 | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | RES-01 | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | DR-05 | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | DR-08 | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | REC-04 | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | ENC-01 | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | BKP-01 | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | ENC-02 | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | OPS-01 | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | OPS-02 | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | UPG-01 | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | VER-08 | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | PERF-02 | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | SOAK-mini | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | SEC-05 | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | PORT-01 | catalog 已列入但尚未實作，缺證據 |
| 尚未實作 | PORT-02 | catalog 已列入但尚未實作，缺證據 |
| 場景 BLOCKED | NET-01 | no watchdog device on this Docker engine; fencing of an isolated primary can only be demonstrated on hosts with a watchdog (inventory evidence grade HOST) |

## 3. 需求覆蓋矩陣

| 需求 | 名稱 | 環境 | 狀態 | 場景（狀態） |
|---|---|---|---|---|
| F1 | Oracle 14 表 359 欄轉換 | L | LAB 已驗證 | SCH-01（PASS）、SCH-02（PASS）、SCH-03（PASS）、SCH-06（PASS） |
| F2 | 動態屬性 CRUD、反查、空值語意、非法輸入 | L | LAB 已驗證 | JBN-01（PASS）、JBN-04（PASS）、JBN-07（PASS）、JBN-09（PASS）、JBN-11（PASS）、JBN-15（PASS） |
| F3 | 索引、模型比較、中文排序／罕字／外字 | L | LAB 已驗證 | IDX-01（PASS）、IDX-03（PASS）、MDL-02（PASS）、I18N-01（PASS） |
| F4 | 原子性、冪等、UNKNOWN 交易、同戶併發 | L | LAB 已驗證 | JBN-12（PASS）、TXN-01（PASS）、TXN-02（PASS）、TXN-03（PASS） |
| F5 | 歷史資料分割與保留 | L | LAB 已驗證 | PART-01（PASS） |
| F6 | 可重現資料、全量核對、基準重置 | L／S（規模） | 機制已驗證、待 HOST | DAT-01（PASS）、DAT-03（PASS，待 HOST）、DAT-08（PASS） |
| N1 | 站內自動 failover、RPO=0、RTO、舊主重回 | L 機制／S 主機級 | 機制已驗證、待 HOST | HA-03（PASS，待 HOST）、HA-05（PASS）、HA-06（PASS）、HA-09（PASS，待 HOST） |
| N2 | DCS 失效與分割下的寫入安全 | L 機制／S fencing | 未完成 | NET-01（BLOCKED）、NET-04（PASS）、NET-05（PASS）、NET-07（尚未實作） |
| N3 | 異地備援、受控接管、回切 | L 機制／S | 未完成 | DR-02（PASS）、DR-03（PASS）、DR-05（尚未實作）、DR-08（尚未實作） |
| N4 | 還原、PITR、損壞負測、備份加密、替代工具 | L／S（規模） | 未完成 | REC-01（PASS）、REC-03（PASS）、REC-04（尚未實作）、ENC-01（尚未實作）、BKP-01（尚未實作） |
| N5 | 連線選主、pool 復原、讀己之寫、連線池、連線耗盡 | L | 未完成 | CLI-01（PASS）、CLI-02（尚未實作）、CLI-06（PASS）、POOL-01（尚未實作）、RES-04（PASS） |
| N6 | 安全：TLS、最小權限、機密不外洩、稽核、密碼政策 | L | 未完成 | SEC-01（PASS）、SEC-02（PASS）、AUD-01（PASS）、PWD-01（PASS）、SEC-05（尚未實作） |
| N7 | 靜態加密（社群版無 TDE） | L 部分／S | 未完成 | ENC-02（尚未實作） |
| N8 | 指標與告警 | L | LAB 已驗證 | OBS-01（PASS）、ALR-01（PASS） |
| N9 | 維運：滾動重啟／switchover、小版本升級、參數變更 | L | 未完成 | OPS-01（尚未實作）、OPS-02（尚未實作）、OPS-03（PASS） |
| N10 | 大版本升級 | L | 未完成 | UPG-01（尚未實作） |
| N11 | 資源耗盡與完整性巡檢 | L 部分／S | 未完成 | RES-01（尚未實作）、RES-05（PASS）、INT-01（PASS） |
| N12 | 效能代價與穩定性 | L 僅量測／S 下結論 | 未完成 | PERF-02（尚未實作）、SOAK-mini（尚未實作） |
| N13 | 可攜、可重複 | L→S | 未完成 | PORT-01（尚未實作）、PORT-02（尚未實作） |
| N14 | 授權、供應鏈、PG19 相容 | L | 未完成 | VER-01（PASS）、VER-04（PASS）、VER-07（PASS）、VER-08（尚未實作） |

### 3.1 未完成與待補項目的原因

**F6 可重現資料、全量核對、基準重置** — 機制已驗證、待 HOST
- DAT-03 以 LAB 等級通過，但其結論需要 HOST 等級證據，須於獨立機器重測

**N1 站內自動 failover、RPO=0、RTO、舊主重回** — 機制已驗證、待 HOST
- HA-03 以 LAB 等級通過，但其結論需要 HOST 等級證據，須於獨立機器重測
- HA-09 以 LAB 等級通過，但其結論需要 HOST 等級證據，須於獨立機器重測

**N2 DCS 失效與分割下的寫入安全** — 未完成
- NET-01 判定 BLOCKED：no watchdog device on this Docker engine; fencing of an isolated primary can only be demonstrated on hosts with a watchdog (inventory evidence grade HOST)
- NET-07 catalog 已列入但尚未實作，無證據

**N3 異地備援、受控接管、回切** — 未完成
- DR-05 catalog 已列入但尚未實作，無證據
- DR-08 catalog 已列入但尚未實作，無證據

**N4 還原、PITR、損壞負測、備份加密、替代工具** — 未完成
- REC-04 catalog 已列入但尚未實作，無證據
- ENC-01 catalog 已列入但尚未實作，無證據
- BKP-01 catalog 已列入但尚未實作，無證據

**N5 連線選主、pool 復原、讀己之寫、連線池、連線耗盡** — 未完成
- CLI-02 catalog 已列入但尚未實作，無證據
- POOL-01 catalog 已列入但尚未實作，無證據

**N6 安全：TLS、最小權限、機密不外洩、稽核、密碼政策** — 未完成
- SEC-05 catalog 已列入但尚未實作，無證據

**N7 靜態加密（社群版無 TDE）** — 未完成
- ENC-02 catalog 已列入但尚未實作，無證據

**N9 維運：滾動重啟／switchover、小版本升級、參數變更** — 未完成
- OPS-01 catalog 已列入但尚未實作，無證據
- OPS-02 catalog 已列入但尚未實作，無證據

**N10 大版本升級** — 未完成
- UPG-01 catalog 已列入但尚未實作，無證據

**N11 資源耗盡與完整性巡檢** — 未完成
- RES-01 catalog 已列入但尚未實作，無證據

**N12 效能代價與穩定性** — 未完成
- PERF-02 catalog 已列入但尚未實作，無證據
- SOAK-mini catalog 已列入但尚未實作，無證據

**N13 可攜、可重複** — 未完成
- PORT-01 catalog 已列入但尚未實作，無證據
- PORT-02 catalog 已列入但尚未實作，無證據

**N14 授權、供應鏈、PG19 相容** — 未完成
- VER-08 catalog 已列入但尚未實作，無證據

### 3.2 各需求的社群版作法與已知限制

**F1 Oracle 14 表 359 欄轉換**

- 社群版作法：Flyway DDL 版本化遷移；compat landing 層保留來源型別，ecif 生產層改用原生型別＋範圍 CHECK
- 已知缺口或限制：原 12 個 PK 與 2 個 identity-only 差異必須逐欄記錄並核准；numeric(p,0) 轉 smallint／integer／bigint 的邊界須實測；空字串＝NULL 與 NLS 日期語意無法由 DDL 消除，須在應用層處理；無 Oracle 環境可同場往返比對

**F2 動態屬性 CRUD、反查、空值語意、非法輸入**

- 社群版作法：每客戶一列 JSONB 文件，所有寫入經受控 SECURITY DEFINER API 函式，root 物件由 CHECK 約束
- 已知缺口或限制：JSONB 本身無 schema 強制，合法性完全依賴 API 函式與 CHECK；SQL NULL／JSON null／missing／空字串四態須由明確 truth table 定義，資料庫不會自動一致；社群版無 VPD／Label Security 等列級自動遮蔽

**F3 索引、模型比較、中文排序／罕字／外字**

- 社群版作法：B-tree、GIN jsonb_ops、expression 索引三種 profile 對照；ICU collation 處理中文排序
- 已知缺口或限制：ICU 與 glibc collation 版本變更會使既有索引失效，須鎖定 collation 版本並納入升級檢查；罕字與外字能否正確顯示取決於用戶端字型與 Unicode 版本，資料庫端只能保證碼位與位元組往返無損；JSONB 欄位有 GIN 或 expression 索引時無法 HOT update

**F4 原子性、冪等、UNKNOWN 交易、同戶併發**

- 社群版作法：receipt＋audit 與業務變更同一交易；request_id 冪等鍵＋CAS 版本；控制節點獨立 client ledger
- 已知缺口或限制：無分散式交易協調器，跨資料庫原子性不在範圍內；UNKNOWN 交易只能由 client ledger 與資料庫 receipt 事後核對解析，資料庫單方無法判定；同列不同 key 的 JSONB 更新仍會互相鎖等待

**F5 歷史資料分割與保留**

- 社群版作法：audit／receipt／event 按月宣告式 RANGE 分割；保留期以 DETACH PARTITION 後 DROP 執行
- 已知缺口或限制：社群版無自動分割維護，未來分割須自建排程建立，漏建會導致寫入失敗；本輪不引入 pg_partman／pg_cron，排程由控制節點負責；DETACH CONCURRENTLY 仍需短暫鎖

**F6 可重現資料、全量核對、基準重置**

- 社群版作法：決定性產生器（固定 seed／base_time／字典版本）＋COPY 載入；按 PK 分片 canonical hash 核對
- 已知缺口或限制：本機 profile 上限 10 萬戶，50 萬戶以上與載入吞吐結論需獨立機器；Docker Desktop 檔案共享層的 fsync 行為與獨立機器不同，載入耗時不可外推

**N1 站內自動 failover、RPO=0、RTO、舊主重回**

- 社群版作法：Patroni 4.1.x＋etcd 3.7.x；synchronous_mode=quorum 搭配 synchronous_mode_strict=true
- 已知缺口或限制：本機只能證明選主與同步確認機制正確，RTO／RPO 的秒級數字不具主機級代表性；缺 watchdog 時舊主隔離只能靠容器停止，不等於真實 fencing

**N2 DCS 失效與分割下的寫入安全**

- 社群版作法：etcd lease 到期即降級；failsafe_mode 開關皆納入必測；獨立機器以 Patroni watchdog 做 fencing
- 已知缺口或限制：本機 Docker Desktop（WSL2）無法提供 watchdog 裝置，需要真實 fencing 的場景一律標 BLOCKED，不以 TCP 斷線或容器停止充數；failsafe_mode=true 會在 DCS 全失時維持寫入，屬可用性與安全性的取捨，必須依實測給建議值

**N3 異地備援、受控接管、回切**

- 社群版作法：站點 B 為獨立 scope 的 Patroni standby cluster，跨站非同步複寫；repo 以 archive-get 補 WAL 缺口
- 已知缺口或限制：跨站為非同步，RPO 必然大於 0 且需實測回報實際 ACK 缺口；社群版無跨站自動仲裁，接管一律要求先取得舊站隔離證據，屬人工決策點；本機無法驗證真實 WAN 行為與主機級隔離

**N4 還原、PITR、損壞負測、備份加密、替代工具**

- 社群版作法：pgBackRest 雙 repo（repo1 站內、repo2 異地）＋repo 加密＋從 standby 備份；替代路徑為 PG 原生增量備份
- 已知缺口或限制：pgBackRest 於 2026-04 曾宣布停止維護、同年 05 才由贊助聯盟續資，單一維護者風險未解除，必須保留替代演練；2.59.3 之前產生的加密子金鑰可能過弱，且升級不足以修復，須在新 repo 重建 stanza；大資料量的還原耗時結論需獨立機器

**N5 連線選主、pool 復原、讀己之寫、連線池、連線耗盡**

- 社群版作法：pgJDBC 多主機 URL＋targetServerType=primary；HikariCP 連線池；PgBouncer 可開關
- 已知缺口或限制：pgJDBC 只在建立新連線時重新選主，既有交易不會自動搬移，切換期間必有 UNKNOWN；PgBouncer transaction pooling 下 session 層狀態（暫存表、SET、advisory lock、具名 prepared statement）不可跨交易保留；讀己之寫需明確的 LSN barrier，synchronous_commit=on 不等於副本已 replay

**N6 安全：TLS、最小權限、機密不外洩、稽核、密碼政策**

- 社群版作法：全鏈路 TLS（client verify-full、複寫、Patroni REST、etcd mTLS、pgBackRest TLS）、SCRAM-SHA-256、hostssl only、角色分離、pgaudit、credcheck
- 已知缺口或限制：pgaudit 輸出落在伺服器日誌，社群版無內建防竄改稽核保險庫，集中化與不可否認性須由外部日誌管線負責；credcheck 只能做密碼複雜度與重用檢查，無集中式身分治理；Patroni REST 的 /metrics 端點不受 basic auth 保護，只能靠 TLS 與網路分段

**N7 靜態加密（社群版無 TDE）**

- 社群版作法：缺口；替代組合為磁碟層 LUKS＋pgBackRest repo 加密＋pgcrypto 欄位級加密
- 已知缺口或限制：社群版 PostgreSQL 無 TDE，三項替代皆不等價：LUKS 只防實體竊取、對已掛載的作業系統透明；pgcrypto 的金鑰管理與輪替完全由應用層負責，且加密欄位無法使用一般索引與範圍查詢；LUKS 需真實區塊裝置，本機只能驗證 repo 加密與 pgcrypto 部分

**N8 指標與告警**

- 社群版作法：Prometheus＋Alertmanager 位於被測叢集外；Patroni／etcd 內建 metrics，PostgreSQL／pgBackRest／PgBouncer 用 exporter
- 已知缺口或限制：指標名稱隨 exporter 版本變動（已實測 pgbouncer_exporter 的 README 與實際指標名不一致），升級 exporter 須重跑規則單元測試；pgbackrest_exporter 預設 600 秒採集一次，備份類告警的時間解析度受限；A 級授權範圍內無 node_exporter 以外的檔案系統可用空間來源，本輪不納入主機磁碟可用量告警

**N9 維運：滾動重啟／switchover、小版本升級、參數變更**

- 社群版作法：Patroni 原生程序：switchover、rolling restart、reload 與 pending_restart 管理
- 已知缺口或限制：小版本升級為容器映像輪替，版本混用期間的限制須明示；需要重啟才生效的參數會留下 pending_restart 狀態，必須在維護視窗內清除；本機停頓時間不具主機級代表性

**N10 大版本升級**

- 社群版作法：於還原出來的隔離 clone 上以 pg_upgrade 演練 18→19，驗證後再規劃正式路徑
- 已知缺口或限制：pg_upgrade 需停機，Patroni 無內建大版本升級編排，整套程序須自行撰寫並演練；--link 模式失敗無法回退，必須先有可用備份；Patroni 4.1.5 的相容宣告止於 PG 18.6，PG 19 屬未宣告支援組合；零停機的邏輯複寫升級路徑本輪不做

**N11 資源耗盡與完整性巡檢**

- 社群版作法：磁碟滿與 archive 失效的受控注入；data checksums、amcheck、pgbackrest verify 三層完整性檢查
- 已知缺口或限制：社群版無 Resource Manager，無法對連線或查詢設定 CPU／IO 配額，只能以 statement_timeout／lock_timeout／idle_in_transaction_session_timeout 與 max_connections 近似；真實磁碟寫滿的 I/O 錯誤行為在容器內不具代表性；amcheck 需逐索引執行且會佔用資源

**N12 效能代價與穩定性**

- 社群版作法：pgbench 自訂腳本取得與 harness 無關的基準，另跑 ECIF 混合負載；single／async／quorum strict 三種 durability 對照；2 小時縮短版 soak
- 已知缺口或限制：本機引擎僅 6 vCPU／12 GB 且與其他容器共用，所有吞吐與延遲數字只能作為相對比較，不得外推為容量結論；72 小時完整 soak 與飽和曲線需獨立機器；不得為了變快關閉 fsync

**N13 可攜、可重複**

- 社群版作法：一組映像＋inventory 注入身分；離線 bundle 匯出映像 tar 與 checksums；以 docker-in-docker 預演多主機路徑
- 已知缺口或限制：Docker Desktop（WSL2）與獨立機器 Docker Engine 的 fsync 與網路行為不同；dind 預演只能驗證 context、憑證分發與位址宣告的程式路徑，不等於真實多主機網路；主機端 fault injector 本輪僅定義介面

**N14 授權、供應鏈、PG19 相容**

- 社群版作法：versions.lock.yaml 鎖定版本與 digest；Syft 產 SBOM、授權閘門阻擋 C 級與未知授權；Trivy 掃 CVE；PG19 另開相容 Gate
- 已知缺口或限制：Patroni 4.1.5 的相容宣告止於 PG 18.6，PG 19 預設 max_locks_per_transaction=64 使鎖表容量減半，須顯式設 128 並標示為未宣告支援組合；pgBackRest／Patroni／etcd 不在 PostgreSQL CNA 涵蓋範圍，其安全問題可能沒有 CVE 編號，CVE 掃描對這三者存在系統性盲區

## 4. 場景明細

「最新一次 run」是該場景最後一個 run 目錄內的重複次數與其中通過數；「累計」涵蓋所有曾經記錄過的執行，包含開發過程中的失敗。

### Phase 0（3 項）

| ID | 標題 | 需求 | 優先 | 最低環境 | 證據上限 | 狀態 | 最新一次 run | 累計 | 本次等級 | 證據 |
|---|---|---|---|---|---|---|---|---|---|---|
| VER-01 | 元件版本解析與鎖定 | N14 | P0 | L | LAB | PASS | 1/1 通過 | PASS 2 | LAB | `out/runs/20261208-195506-local-min/VER-01/result.json` |
| VER-04 | 授權清冊與 SBOM 閘門 | N14 | P0 | L | LAB | PASS | 1/1 通過 | PASS 2 | LAB | `out/runs/20261208-195506-local-min/VER-04/result.json` |
| VER-07 | 核心能力探測與環境基線 | N14 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3 | LAB | `out/runs/20261208-210003-local-min/VER-07/result.json` |

判定理由：

- **VER-01** PASS — base and third-party images pinned by digest; selected packages are stable releases; downloaded binary verified by SHA-256 at build time; pg-node-pg18 under pgpoc/pg-node:pg18 is the image recorded in the lock; pg-node-pg19 under pgpoc/pg-node:pg19 is the image recorded in the lock; repo under pgpoc/repo:poc is the image recorded in the lock; pgbouncer under pgpoc/pgbouncer:poc is the image recorded in the lock; tools under pgpoc/tools:poc is the image recorded in the lock; harness under pgpoc/harness:poc is the image recorded in the lock; PostgreSQL 19 forward track built alongside the main track
- **VER-04** PASS — gate report is newer than the last recorded image build; 15 selected components confirmed from licence texts; 19 Java dependencies, all class A; image SBOMs and vulnerability scans included; nothing blocking in the gate
- **VER-07** PASS — doctor ran inside the harness container; netem capability concluded: UNSUPPORTED; iptables capability concluded: SUPPORTED; watchdog capability concluded: UNSUPPORTED; docker: PASS (29.10.1 / 29.10.1); docker compose: PASS (5.8.1); docker buildx: PASS (github.com/docker/buildx v0.39.1 334b63fe2bb0f0e89a8fd067704a0d113f57ec25); tools image: PASS (pgpoc/tools:poc); engine free memory: PASS (7673 MB available, inventory needs 5000 MB (11 deployment containers already running)); deployment images: PASS (present)

### Phase 1（4 項）

| ID | 標題 | 需求 | 優先 | 最低環境 | 證據上限 | 狀態 | 最新一次 run | 累計 | 本次等級 | 證據 |
|---|---|---|---|---|---|---|---|---|---|---|
| HA-03 | 停止 primary 容器後的自動選主 | N1 | P0 | L | HOST | PASS（待 HOST） | 1/1 通過 | PASS 7 | LAB | `out/runs/20261208-200523-local-min/HA-03/result.json` |
| REC-01 | 全量備份還原到隔離實例並核對 | N4 | P0 | L | LAB | PASS | 1/1 通過 | PASS 6 | LAB | `out/runs/20261208-210003-local-min/REC-01/result.json` |
| SEC-01 | TLS 驗證與明文連線拒絕 | N6 | P0 | L | LAB | PASS | 1/1 通過 | PASS 6、FAIL 3 | LAB | `out/runs/20261208-192414-local-min/SEC-01/result.json` |
| OBS-01 | 指標覆蓋與 counter 重置語意 | N8 | P0 | L | LAB | PASS | 1/1 通過 | PASS 6、FAIL 1 | LAB | `out/runs/20261208-210003-local-min/OBS-01/result.json` |

判定理由：

- **HA-03** PASS — acknowledged writes lost = 0; never more than one running leader; rows without a ledger intent = 0; a different member was promoted (pg-a3); promotion within 60 s (34.098 s); writes acknowledged before and after the failover
- **REC-01** PASS — restored marker data identical to the primary (5000:3f6aad959e78916ecbd26e1c52c88bcf); backup recorded in repository info
- **SEC-01** PASS — PostgreSQL accepts verify-full TLS with the deployment CA; PostgreSQL refuses plain-text connections through the hostnossl reject rule; client refuses a server certificate from an untrusted CA; client refuses a certificate whose names do not match the host; the same address passes when only the CA is checked (host name was the reason); Patroni REST answers over TLS; Patroni REST refuses plain HTTP; Patroni certificate is not trusted outside the deployment CA; Patroni refuses state changes without a client certificate; Patroni refuses state changes without credentials even with a valid certificate; etcd refuses clients without a certificate; etcd requires credentials in addition to the certificate; pgBackRest repository refuses certificates that are not listed; pgBackRest repository accepts a listed cluster member
- **OBS-01** PASS — all 12 scrape targets up; series patroni_primary present (3); series patroni_postgres_timeline present (3); series patroni_dcs_last_seen present (3); series pg_up present (3); series pg_stat_archiver_failed_count present (3); series etcd_server_has_leader present (3); series pgbackrest_exporter_status present (1); promtool rule unit tests and rule checks pass on the deployed files; Alertmanager ready

### Phase 2（23 項）

| ID | 標題 | 需求 | 優先 | 最低環境 | 證據上限 | 狀態 | 最新一次 run | 累計 | 本次等級 | 證據 |
|---|---|---|---|---|---|---|---|---|---|---|
| SCH-01 | 359 欄逐欄轉換覆蓋率 | F1 | P0 | L | LAB | PASS | 1/1 通過 | PASS 4、FAIL 3 | LAB | `out/runs/20261208-195933-local-min/SCH-01/result.json` |
| SCH-02 | 數值精度與原生型別邊界 | F1 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3 | LAB | `out/runs/20261208-195933-local-min/SCH-02/result.json` |
| SCH-03 | 字串語意、長度與中文往返 | F1 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3、FAIL 1 | LAB | `out/runs/20261208-195933-local-min/SCH-03/result.json` |
| SCH-06 | CAMR 權限碼與 ordinal 對位 | F1 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3、FAIL 1 | LAB | `out/runs/20261208-195933-local-min/SCH-06/result.json` |
| DAT-01 | 決定性產生器的可重現性 | F6 | P0 | L | LAB | PASS | 1/1 通過 | PASS 2 | LAB | `out/runs/20261208-195933-local-min/DAT-01/result.json` |
| DAT-03 | 全量核對與關聯完整性 | F6 | P0 | L | HOST | PASS（待 HOST） | 1/1 通過 | PASS 4 | LAB | `out/runs/20261208-195933-local-min/DAT-03/result.json` |
| DAT-08 | 基準重置與連續模式 | F6 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3、FAIL 1 | LAB | `out/runs/20261208-195933-local-min/DAT-08/result.json` |
| JBN-01 | 動態屬性建立與同交易稽核 | F2 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3 | LAB | `out/runs/20261208-195933-local-min/JBN-01/result.json` |
| JBN-04 | 屬性反查選擇率與結果集精確性 | F2 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3 | LAB | `out/runs/20261208-195933-local-min/JBN-04/result.json` |
| JBN-07 | 單 key 與多 key 更新的局部性 | F2 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3、FAIL 2 | LAB | `out/runs/20261208-195933-local-min/JBN-07/result.json` |
| JBN-09 | key 刪除與 JSON null 的區分 | F2 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3 | LAB | `out/runs/20261208-195933-local-min/JBN-09/result.json` |
| JBN-11 | 空值四態真值表 | F2 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3 | LAB | `out/runs/20261208-195933-local-min/JBN-11/result.json` |
| JBN-12 | 同戶併發更新與版本競爭 | F4 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3、FAIL 2 | LAB | `out/runs/20261208-195933-local-min/JBN-12/result.json` |
| JBN-15 | 非法輸入與解析層負測 | F2 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3、FAIL 1 | LAB | `out/runs/20261208-195933-local-min/JBN-15/result.json` |
| IDX-01 | PK-only 與 GIN 索引 profile 對照 | F3 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3、FAIL 1 | LAB | `out/runs/20261208-195933-local-min/IDX-01/result.json` |
| IDX-03 | expression 索引與型別轉換防護 | F3 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3 | LAB | `out/runs/20261208-195933-local-min/IDX-03/result.json` |
| MDL-02 | JSONB 與關聯式模型對照 | F3 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3 | LAB | `out/runs/20261208-195933-local-min/MDL-02/result.json` |
| I18N-01 | 中文排序、罕字與外字處理 | F3 | P1 | L | LAB | PASS | 1/1 通過 | PASS 3 | LAB | `out/runs/20261208-195933-local-min/I18N-01/result.json` |
| TXN-01 | 跨表原子性與全或全無 | F4 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3 | LAB | `out/runs/20261208-195933-local-min/TXN-01/result.json` |
| TXN-02 | 冪等鍵與重送語意 | F4 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3 | LAB | `out/runs/20261208-195933-local-min/TXN-02/result.json` |
| TXN-03 | UNKNOWN 交易邊界與解析 | F4 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3 | LAB | `out/runs/20261208-195933-local-min/TXN-03/result.json` |
| PART-01 | 按月宣告式分割與保留期 | F5 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3 | LAB | `out/runs/20261208-195933-local-min/PART-01/result.json` |
| SEC-02 | 角色分離與受控 API 權限 | N6 | P0 | L | LAB | PASS | 1/1 通過 | PASS 3、FAIL 1 | LAB | `out/runs/20261208-195933-local-min/SEC-02/result.json` |

判定理由：

- **SCH-01** PASS — the catalogue describes all 359 source columns; every source column resolves to a column that exists: 0 unresolved; every column has the declared type: 0 differ; every converted number carries a range constraint: 0 without one; the 12 source key columns are recorded and are keys here; the 2 columns that gained a key of their own are recorded; the columns the target leaves behind are recorded: 4; the landing layer keeps the wide decimal form: 113 columns; the target layer has no wide decimal columns left: 0
- **SCH-02** PASS — the target accepts 999 in db_cifpsn_zipno1: OK; the landing layer accepts 999 in db_cifpsn_zipno1: OK; both layers store 999 in db_cifpsn_zipno1 as the same number; the target accepts -999 in db_cifpsn_zipno1: OK; the landing layer accepts -999 in db_cifpsn_zipno1: OK; both layers store -999 in db_cifpsn_zipno1 as the same number; the target accepts 0 in db_cifpsn_zipno1: OK; the landing layer accepts 0 in db_cifpsn_zipno1: OK; both layers store 0 in db_cifpsn_zipno1 as the same number; the target refuses 1000 in db_cifpsn_zipno1 with 23514; a value past the range of db_cifpsn_zipno1 is never stored wrapped around; the target refuses -1000 in db_cifpsn_zipno1 with 23514; a value past the range of db_cifpsn_zipno1 is never stored wrapped around; the target accepts 99999999 in db_cifpsn_ludate: OK; the landing layer accepts 99999999 in db_cifpsn_ludate: OK; both layers store 99999999 in db_cifpsn_ludate as the same number; the target accepts -99999999 in db_cifpsn_ludate: OK; the landing layer accepts -99999999 in db_cifpsn_ludate: OK; both layers store -99999999 in db_cifpsn_ludate as the same number; the target accepts 0 in db_cifpsn_ludate: OK; the landing layer accepts 0 in db_cifpsn_ludate: OK; both layers store 0 in db_cifpsn_ludate as the same number; the target refuses 100000000 in db_cifpsn_ludate with 23514; a value past the range of db_cifpsn_ludate is never stored wrapped around; the target refuses -100000000 in db_cifpsn_ludate with 23514; a value past the range of db_cifpsn_ludate is never stored wrapped around; the target accepts 999999999999 in db_cifpsn_luactno: OK; the landing layer accepts 999999999999 in db_cifpsn_luactno: OK; both layers store 999999999999 in db_cifpsn_luactno as the same number; the target accepts -999999999999 in db_cifpsn_luactno: OK; the landing layer accepts -999999999999 in db_cifpsn_luactno: OK; both layers store -999999999999 in db_cifpsn_luactno as the same number; the target accepts 0 in db_cifpsn_luactno: OK; the landing layer accepts 0 in db_cifpsn_luactno: OK; both layers store 0 in db_cifpsn_luactno as the same number; the target refuses 1000000000000 in db_cifpsn_luactno with 23514; a value past the range of db_cifpsn_luactno is never stored wrapped around; the target refuses -1000000000000 in db_cifpsn_luactno with 23514; a value past the range of db_cifpsn_luactno is never stored wrapped around; the target refuses 32768 in db_cifpsn_zipno1 with 22003; a value past the range of db_cifpsn_zipno1 is never stored wrapped around; the target refuses 65536 in db_cifpsn_zipno1 with 22003; a value past the range of db_cifpsn_zipno1 is never stored wrapped around; the target accepts 1.5 in db_cifpsn_zipno1: OK; the landing layer accepts 1.5 in db_cifpsn_zipno1: OK; both layers store 1.5 in db_cifpsn_zipno1 as the same number; the target accepts 2.5 in db_cifpsn_zipno1: OK; the landing layer accepts 2.5 in db_cifpsn_zipno1: OK; both layers store 2.5 in db_cifpsn_zipno1 as the same number; the target accepts 123456789012 in db_cifpsn_luactno: OK; the landing layer accepts 123456789012 in db_cifpsn_luactno: OK; both layers store 123456789012 in db_cifpsn_luactno as the same number; the target accepts 000000000123 in db_cifpsn_luactno: OK; the landing layer accepts 000000000123 in db_cifpsn_luactno: OK; both layers store 000000000123 in db_cifpsn_luactno as the same number; a twelve digit identifier reads back exactly; an identifier written with leading zeros reads back as the number it is
- **SCH-03** PASS — the value for common Han characters reads back exactly as written; the value for common Han characters is a value, not an absent one; the value for a character from a supplementary plane reads back exactly as written; the value for a character from a supplementary plane is a value, not an absent one; the value for a character from the private use area reads back exactly as written; the value for a character from the private use area is a value, not an absent one; the value for a base letter followed by a combining mark reads back exactly as written; the value for a base letter followed by a combining mark is a value, not an absent one; the value for the precomposed form of the same word reads back exactly as written; the value for the precomposed form of the same word is a value, not an absent one; the value for a double quote reads back exactly as written; the value for a double quote is a value, not an absent one; the value for a backslash reads back exactly as written; the value for a backslash is a value, not an absent one; the value for a newline reads back exactly as written; the value for a newline is a value, not an absent one; the value for a comma and a tab reads back exactly as written; the value for a comma and a tab is a value, not an absent one; the value for trailing and leading spaces reads back exactly as written; the value for trailing and leading spaces is a value, not an absent one; the value for exactly the declared length reads back exactly as written; the value for exactly the declared length is a value, not an absent one; the value for one character past the declared length was refused with 22001; a value past the declared length is refused as too long, not cut: 22001; the value for the empty string reads back exactly as written; the value for the empty string is a value, not an absent one; the value for upper case letters reads back exactly as written; the value for upper case letters is a value, not an absent one; the value for the same letters in lower case reads back exactly as written; the value for the same letters in lower case is a value, not an absent one; an empty name and an absent name are told apart by the query that asks for each; comparison tells upper case from lower case; the database stores text as UTF-8
- **SCH-06** PASS — only the pairs that can be read keep their place, and they keep their own numbers: [3, 50]; a code used by two slots produces no option at all; the pair in the last slot is not lost; the gap before the second pair does not pull it forward; a permission flag the target does not understand produces no entry; a permission slot the source left empty produces no entry; the remaining eighteen permission slots are kept: 18; a permission flag keeps the number of the slot it came from; a code with no label is isolated; a label with no code is isolated; both slots that share a code are isolated, not merged into one; a permission flag outside the understood values is isolated; exactly the five ambiguous slots are isolated: 5; the scalar columns of the source row reach the definition; the conversion leaves a snapshot of the version it produced
- **DAT-01** PASS — the identifier of the data set does not depend on how the work is divided; the two runs really did cut the work differently: 4 pieces against 32; every table has the same number of rows and the same hash from both runs; both runs produced the same number of rows in total; the manifest names the columns, the key and every piece, and the pieces add up
- **DAT-03** PASS — every table holds the rows the manifest describes and hashes to the same value: ; there are no customers with the same identifier twice: 0; there are no attribute documents with no customer: 0; there are no account attributions with no customer: 0; there are no account attributions with no account: 0; there are no trail entries for a customer that does not exist: 0; there are no notifications for a customer that does not exist: 0; there are no definitions with no option document: 0; there are no documents whose root is not an object: 0; there are no versions that disagree between the customer and the document: 0; the trail holds two seeded entries per customer: 2000 for 1000 customers; each customer was taken from nothing to an empty document and then to its values; the simulated notifications are the fixture the manifest describes: 475; every trail entry is in one of the months: 2000 of 2000
- **DAT-08** PASS — the change really did move the data away from the baseline; returning to the baseline in round 1 restores every hash; returning to the baseline in round 2 restores every hash; the rebuild leaves the same indexes in place; carrying on without returning keeps the change; the change made in continuous mode can be followed in the trail; the data set is back at its baseline when the scenario finishes
- **JBN-01** PASS — the first change to a customer produces version 1; a customer has exactly one attribute row; the stored document is an object; the row version and the authoritative version agree; attribute 1023 is present in the stored document; attribute 1002 is present in the stored document; attribute 1029 is present in the stored document; attribute 1015 is present in the stored document; attribute 1009 is present in the stored document; attribute 1003 is present in the stored document; the change left exactly one audit entry and one receipt, both naming the request; a customer with no attributes carries an empty object, not an absent row; an attribute that is not defined is refused: JB006 ERROR: attribute 9999 is not defined   Where: PL/pgSQL function ecif_api.validate_value(text,jsonb,character) line 16 at RAISE PL/pgSQL function ecif_api.apply_change(text,uuid,text,text,bigint,text,t...; an attribute this kind of customer cannot carry is refused: JB012 ERROR: attribute 1028 is not available to customer kind C   Where: PL/pgSQL function ecif_api.validate_value(text,jsonb,character) line 22 at RAISE PL/pgSQL function ecif_api.apply_change(text,uuid,te...; a refused change leaves no attribute row and no receipt behind; no part of an open change is visible to another session; every part of the change becomes visible together; the shape that repeats its bookkeeping per value is the larger one: 884 against 173 bytes; both shapes hold the same value for every attribute
- **JBN-04** PASS — the lookup for 2019="4" at 0.100% returns exactly the 1 customers that hold it; the lookup for 2033=false at 0.900% returns exactly the 9 customers that hold it; the lookup for 1154=false at 5.000% returns exactly the 50 customers that hold it; the lookup for 1111=false at 8.500% returns exactly the 85 customers that hold it; a number and the characters that spell it are not the same value; a query for two conditions at once returns exactly the customers that hold both; a query for either condition returns exactly the customers that hold one of them
- **JBN-07** PASS — a document of repeated text is stored far smaller than it reads: 386 against 11508 bytes; a document whose content does not compress is stored near its full size: 11167 against 386 bytes for the same length; the document that does not compress no longer fits beside its row: 16384 bytes are held outside it; only the key the change named moved: [1023]; sending the same change twice returns the same result; sending the same change twice leaves at most one effect; the trail records who made the change; the trail records which version of the definition the value was written against
- **JBN-09** PASS — a value recorded as unknown keeps its key and is of the null type; an attribute that was never set has no key; removing a key that is there reports it as removed; a removed key is gone from the document, not left holding a null; removing one key leaves the key recorded as unknown alone; the interface reports an unknown value and an absent key as different states; removing a key that is not there reports that nothing changed, every time; a removal that changed nothing writes no trail entry and does not move the version; the removal is traceable to the request that asked for it
- **JBN-11** PASS — a value recorded as unknown has a key and is of the null type; a key that was never set has no key and no type; an empty string has a key, is of the string type and reads back as nothing; the text form cannot tell an unknown value from an absent key, so it must not be used to decide which one a document holds; the key-existence test does tell an unknown value from an absent key; an empty string is not an absent value; a customer with no attributes holds an empty object; the interface refuses any document whose root is not an object; the table constraint refuses a root that is not an object even when written directly; the table refuses an absent document even when written directly
- **JBN-12** PASS — the attribute two writers shared holds the last value that took effect: wanted c-12, found c-12; the attribute its own writer owned holds the last value that took effect: wanted e-12, found e-12; the version chain of the shared customer has no gap; two writers on one customer really did race: 24 version conflicts and 0 lock timeouts were recorded
- **JBN-15** PASS — a decimal the definition allows is stored with every digit it was given; the same key twice in one document is refused with JB011: JB011 ERROR: change text must be a json object with unique keys   Where: PL/pgSQL function ecif_api.apply_change(text,uuid,text,text,bigint,text,text[],text,timestamp with time zone,text) line 102 at RAISE ...; a document whose keys repeat is refused rather than resolved by keeping one of them; a zero byte written as an escape is refused with JB011: JB011 ERROR: change text must be a json object with unique keys   Where: PL/pgSQL function ecif_api.apply_change(text,uuid,text,text,bigint,text,text[],text,timestamp with time zone,text) line 102 at RAISE ...; a number with more digits than the value may hold is refused with JB009: JB009 ERROR: attribute 1028 value is larger than its 256 byte limit   Where: PL/pgSQL function ecif_api.validate_value(text,jsonb,character) line 40 at RAISE PL/pgSQL function ecif_api.apply_change(text,uui...; a value that is not a number at all is refused with JB011: JB011 ERROR: change text must be a json object with unique keys   Where: PL/pgSQL function ecif_api.apply_change(text,uuid,text,text,bigint,text,text[],text,timestamp with time zone,text) line 102 at RAISE ...; a number written as positive infinity is refused with JB011: JB011 ERROR: change text must be a json object with unique keys   Where: PL/pgSQL function ecif_api.apply_change(text,uuid,text,text,bigint,text,text[],text,timestamp with time zone,text) line 102 at RAISE ...; an attribute the dictionary does not define is refused with JB006: JB006 ERROR: attribute 9999 is not defined   Where: PL/pgSQL function ecif_api.validate_value(text,jsonb,character) line 16 at RAISE PL/pgSQL function ecif_api.apply_change(text,uuid,text,text,bigint,text,t...; an attribute this kind of customer cannot carry is refused with JB012: JB012 ERROR: attribute 2018 is not available to customer kind P   Where: PL/pgSQL function ecif_api.validate_value(text,jsonb,character) line 22 at RAISE PL/pgSQL function ecif_api.apply_change(text,uuid,te...; an attribute the other kind of customer carries is refused with JB012: JB012 ERROR: attribute 1028 is not available to customer kind C   Where: PL/pgSQL function ecif_api.validate_value(text,jsonb,character) line 22 at RAISE PL/pgSQL function ecif_api.apply_change(text,uuid,te...; a document that is not an object is refused with JB011: JB011 ERROR: change text must be a json object with unique keys   Where: PL/pgSQL function ecif_api.apply_change(text,uuid,text,text,bigint,text,text[],text,timestamp with time zone,text) line 102 at RAISE ...; text that is not a document at all is refused with JB011: JB011 ERROR: change text must be a json object with unique keys   Where: PL/pgSQL function ecif_api.apply_change(text,uuid,text,text,bigint,text,text[],text,timestamp with time zone,text) line 102 at RAISE ...; text that is not valid is refused before it reaches the server; no refused document changed anything: the table hashes the same before and after; only the one legal change left a receipt and a trail entry
- **IDX-01** PASS — both arrangements answer the containment question identically; both arrangements answer the key-existence question identically; without a document index a change to the document can be made in place: 15 of 15; with a document index no change to the document can be made in place: 0 of 15
- **IDX-03** PASS — the guarded conversion lets the index be built over every document: OK; the range query finds the customers whose value is a number inside it; the range query returns neither the customer without the attribute nor the one whose value is not a number; paging by the indexed expression returns each row once; a conversion without a type test fails on the row whose value is text: 22P02 ERROR: invalid input syntax for type numeric: "not a number"; the conversion yields a number for every row it is applied to; the converted value is the one the document holds: 100.00
- **MDL-02** PASS — the two document shapes hold the same value for every attribute of every customer; the row shape holds exactly the attributes the document shape holds; reading everything a customer has returns the same values from both document shapes; reading everything a customer has returns the same values from the row shape too; the range query finds the same customers in the document shape and the row shape: 43 against 43
- **I18N-01** PASS — the reading orders this model uses are present; the reading order differs from byte order, which is the reason it exists; stroke order puts a one stroke character before a two stroke one and that before a three stroke one; byte order puts a plain letter before any Han character; a range means different things under different orderings, and both are recorded; no ordering here merges two characters that are not the same; every character comes back with the code points it went in with; no ordering in use has moved under the indexes built on it
- **TXN-01** PASS — breaking the change after the base row was written leaves every table exactly as it was; breaking the change after the customer was registered leaves every table exactly as it was; breaking the change after the attributes, the trail entry and the receipt were written leaves every table exactly as it was; breaking the change after the notification was written leaves every table exactly as it was; the change commits when nothing breaks: committed; every table the change touches moved together: {base_rows=1, registry_rows=1, attribute_rows=1, audit_rows=1, receipts=1, events=1}; the request left exactly one effect; no trail entry written while loading data carries a request or a receipt; the chain of versions starts where it should and has one step
- **TXN-02** PASS — every sender of the same request got an answer rather than an error: [OK, OK, OK, OK, OK, OK]; every sender of the same request got the same answer: 1 different ones; sending it again long afterwards returns the same answer; the whole set of sends left one trail entry: 1; the whole set of sends left one receipt: 1; the version moved by one step for the whole set: 1; the receipt records the intent the request carried; a used identifier carrying different business is refused as such: JB005 ERROR: request id 01a2573f-a3d4-7c9a-9cfa-6c8f950e26ec was already used for a different intent   Where: PL/pgSQL function ecif_api.apply_change(text,uuid,text,text,bigint,text,text[],text,timestamp wi...; the refusal is a decision about the request, not a key clash surfacing as one; the refused request changed nothing
- **TXN-03** PASS — the question was put to a primary that is the only one: 1 found; the request that was cut while the change was still open left at most one effect: 0; a request with no receipt left no change either; the request that was committed, reply treated as lost left at most one effect: 1; a request with no receipt left no change either; the request that was committed, caller stopped before its own record was safe left at most one effect: 1; a request with no receipt left no change either; no change the caller was told had succeeded is missing from the database: []; the database holds no change the caller never asked for; every outcome the caller could not determine was settled one way or the other; all three ways of not knowing were exercised: 3
- **PART-01** PASS — the history spans at least four months: 13; a query for one month reads one partition: 1; a query for everything reads them all: 25; a row whose month is not there is refused rather than filed somewhere else: 23514 ERROR: no partition of relation "customer_attr_audit" found for row   Detail: Partition key of the failing row contains (at) = (2029-06-01 00:00:00+00).; the refused row is nowhere in the table; once the month exists the same row is accepted: OK; the row landed in the month it belongs to: customer_attr_audit_2029_06; detaching a month while a reader holds the table was measured: 1956 ms; the sweep removed exactly the months it said it would: 6 against 6; every month still there is inside the retention window, starting at 2026_06; the table still answers queries after the sweep
- **SEC-02** PASS — the role that owns the functions cannot log in and is not a superuser; only the administration role is both able to log in and a superuser: 1; the business role holds no privilege on any table; no function in the protected schemas may be run by everyone; every function the business role may run is one that runs as the owner; every function pins the names it resolves rather than taking them from the caller; the business role cannot change a customer's attributes directly: 42501 ERROR: permission denied for schema ecif   Position: 8; the business role cannot write a trail entry directly: 42501 ERROR: permission denied for schema poc   Position: 13; the business role cannot write a receipt directly: 42501 ERROR: permission denied for schema poc   Position: 13; the business role cannot change a definition directly: 42501 ERROR: permission denied for schema ecif   Position: 8; the business role cannot read a customer's attributes directly: 42501 ERROR: permission denied for schema ecif   Position: 15; the business role cannot read the receipts directly: 42501 ERROR: permission denied for schema poc   Position: 15; the business role cannot create an object in a schema the functions trust: 42501 ERROR: permission denied for schema ecif   Position: 14; the business role cannot reach the worker the interface uses: 42501 ERROR: permission denied for function apply_change; the business role cannot age out a month of history: 42501 ERROR: permission denied for schema poc   Position: 36; the change the business role could not make directly succeeds through the interface; a schema placed in front of the names the function uses receives nothing; the change went to the real table despite the path; nothing a value contained was ever run as an instruction

### Phase 3（14 項）

| ID | 標題 | 需求 | 優先 | 最低環境 | 證據上限 | 狀態 | 最新一次 run | 累計 | 本次等級 | 證據 |
|---|---|---|---|---|---|---|---|---|---|---|
| CLI-01 | 多主機 URL 的 primary 選取 | N5 | P0 | L | LAB | PASS | 1/1 通過 | PASS 2 | LAB | `out/runs/20261208-201540-local-min/CLI-01/result.json` |
| CLI-02 | 連線池在 failover 期間的復原 | N5 | P0 | L | LAB | 尚未實作 | — | — | — | — |
| CLI-06 | 讀己之寫與副本延遲可見性 | N5 | P0 | L | LAB | PASS | 1/1 通過 | PASS 2 | LAB | `out/runs/20261208-201625-local-min/CLI-06/result.json` |
| POOL-01 | PgBouncer 連線池模式與 session 狀態限制 | N5 | P0 | L | LAB | 尚未實作 | — | — | — | — |
| HA-05 | 同步候選減少時的 durability 調整 | N1 | P0 | L | LAB | PASS | 1/1 通過 | PASS 2 | LAB | `out/runs/20261208-200732-local-min/HA-05/result.json` |
| HA-06 | 兩個副本同時失效時的寫入停止 | N1 | P0 | L | LAB | PASS | 1/1 通過 | PASS 2 | LAB | `out/runs/20261208-200917-local-min/HA-06/result.json` |
| HA-09 | 舊 primary 重回叢集與 rewind | N1 | P0 | L | HOST | PASS（待 HOST） | 1/1 通過 | PASS 2、FAIL 1 | LAB | `out/runs/20261208-201155-local-min/HA-09/result.json` |
| NET-01 | primary 失去 DCS 後的自動隔離 | N2 | P0 | S | HOST | BLOCKED | 0/1 通過 | BLOCKED 2 | LAB | `out/runs/20261208-202136-local-min/NET-01/result.json` |
| NET-04 | DCS quorum 失效時的安全停止 | N2 | P0 | L | LAB | PASS | 1/1 通過 | PASS 2 | LAB | `out/runs/20261208-202157-local-min/NET-04/result.json` |
| NET-05 | failsafe_mode 開啟時的行為對照 | N2 | P1 | L | LAB | PASS | 1/1 通過 | PASS 2 | LAB | `out/runs/20261208-202450-local-min/NET-05/result.json` |
| NET-07 | 跨站 WAN 中斷下的站內獨立性 | N2 | P0 | L | LAB | 尚未實作 | — | — | — | — |
| RES-01 | PGDATA 與 WAL 空間耗盡 | N11 | P0 | L | HOST | 尚未實作 | — | — | — | — |
| RES-04 | 連線耗盡與管理通道保留 | N5 | P0 | L | LAB | PASS | 1/1 通過 | PASS 2 | LAB | `out/runs/20261208-201815-local-min/RES-04/result.json` |
| RES-05 | archive 目的端不可用與 WAL 堆積 | N11 | P0 | L | LAB | PASS | 1/1 通過 | PASS 2 | LAB | `out/runs/20261208-201846-local-min/RES-05/result.json` |

判定理由：

- **CLI-01** PASS — with pg-a1 as leader the primary-targeted connection lands on pg-a1; with pg-a1 as leader the secondary-targeted connection lands on a standby (pg-a2); with pg-a2 as leader the primary-targeted connection lands on pg-a2; with pg-a2 as leader the secondary-targeted connection lands on a standby (pg-a1); with pg-a3 as leader the primary-targeted connection lands on pg-a3; with pg-a3 as leader the secondary-targeted connection lands on a standby (pg-a1)
- **CLI-06** PASS — every write visible on the standby after waiting for replay past its commit LSN (0 misses); write not visible on the standby while replay is paused; write visible once replay resumed and passed the commit LSN; barrier released after replay resumed
- **HA-05** PASS — acknowledged writes lost = 0; never more than one writable node; Patroni removed the stopped candidate from synchronous_standby_names; writes kept being acknowledged with one candidate left (867); the returning standby rejoined the synchronous set (ANY 1 ("pg-a1","pg-a2"))
- **HA-06** PASS — acknowledged writes lost = 0; no write acknowledged while no standby could confirm it (0); never more than one writable node; writes resumed once one standby returned
- **HA-09** PASS — former primary accepted no direct write while rejoining (0); acknowledged writes lost = 0; never more than one writable node; the former primary was probed while it rejoined (1 answered probes); former primary streams from the new primary on its timeline; transaction written after the failover is present on the former primary
- **NET-01** BLOCKED — no watchdog device on this Docker engine; fencing of an isolated primary can only be demonstrated on hosts with a watchdog (inventory evidence grade HOST)
- **NET-04** PASS — acknowledged writes lost = 0; never more than one writable node (max 1); writes resume after etcd quorum returns; with failsafe off no write is acknowledged once the leader lock can no longer be renewed (0 after 45 s)
- **NET-05** PASS — acknowledged writes lost = 0; never more than one writable node (max 1); writes resume after etcd quorum returns; with failsafe on the primary keeps accepting writes during the DCS outage (603)
- **RES-04** PASS — application connection beyond the budget refused with 53300 (53300 FATAL: too many connections for role "ecif_app"); monitoring role still connects and sees 10 application sessions; superuser still connects for recovery commands; Patroni REST API still answers; application connections succeed again once the budget is released
- **RES-05** PASS — acknowledged writes lost = 0; transactions kept committing while the repository was down (1891); archive failures visible in pg_stat_archiver (0 -> 15); archive backlog drained up to 000000050000000000000036 after the repository returned; pgBackRest check passes after recovery

### Phase 4（18 項）

| ID | 標題 | 需求 | 優先 | 最低環境 | 證據上限 | 狀態 | 最新一次 run | 累計 | 本次等級 | 證據 |
|---|---|---|---|---|---|---|---|---|---|---|
| DR-02 | standby cluster 的來源切換 | N3 | P0 | L | LAB | PASS | 1/1 通過 | PASS 2 | LAB | `out/runs/20261208-203312-local-min/DR-02/result.json` |
| DR-03 | 缺少隔離證據時拒絕升主 | N3 | P0 | L | LAB | PASS | 1/1 通過 | PASS 2 | LAB | `out/runs/20261208-203436-local-min/DR-03/result.json` |
| DR-05 | 受控跨站接管與同步 canary | N3 | P0 | S | HOST | 尚未實作 | — | — | — | — |
| DR-08 | 受控回切與無交疊寫入 | N3 | P0 | L | HOST | 尚未實作 | — | — | — | — |
| REC-03 | PITR 精確停在標記交易 | N4 | P0 | L | LAB | PASS | 1/1 通過 | PASS 1、FAIL 1 | LAB | `out/runs/20261208-194123-local-min/REC-03/result.json` |
| REC-04 | 備份損壞與金鑰錯誤的負測 | N4 | P0 | L | LAB | 尚未實作 | — | — | — | — |
| ENC-01 | 備份 repo 加密與金鑰強度檢查 | N4 | P0 | L | LAB | 尚未實作 | — | — | — | — |
| BKP-01 | 原生增量備份作為替代路徑 | N4 | P1 | L | LAB | 尚未實作 | — | — | — | — |
| ENC-02 | 靜態加密缺口與替代組合 | N7 | P0 | L | HOST | 尚未實作 | — | — | — | — |
| AUD-01 | pgaudit 稽核涵蓋率與不可否認性 | N6 | P0 | L | LAB | PASS | 1/1 通過 | PASS 1 | LAB | `out/runs/20261208-192710-local-min/AUD-01/result.json` |
| PWD-01 | 密碼政策與 SCRAM 驗證 | N6 | P1 | L | LAB | PASS | 1/1 通過 | PASS 1 | LAB | `out/runs/20261208-192634-local-min/PWD-01/result.json` |
| ALR-01 | 告警規則在真實故障中實際觸發 | N8 | P0 | L | LAB | PASS | 1/1 通過 | PASS 2 | LAB | `out/runs/20261208-202740-local-min/ALR-01/result.json` |
| OPS-01 | 滾動重啟與受控 switchover | N9 | P0 | L | LAB | 尚未實作 | — | — | — | — |
| OPS-02 | 小版本升級與回復路徑 | N9 | P1 | L | LAB | 尚未實作 | — | — | — | — |
| OPS-03 | 可 reload 與需 restart 的參數變更 | N9 | P0 | L | LAB | PASS | 1/1 通過 | PASS 1 | LAB | `out/runs/20261208-193259-local-min/OPS-03/result.json` |
| UPG-01 | pg_upgrade 18→19 升級演練 | N10 | P0 | L | LAB | 尚未實作 | — | — | — | — |
| INT-01 | 完整性巡檢三層檢查 | N11 | P0 | L | LAB | PASS | 1/1 通過 | PASS 1、FAIL 1 | LAB | `out/runs/20261208-193844-local-min/INT-01/result.json` |
| VER-08 | PG 19 相容性 Gate | N14 | P0 | L | LAB | 尚未實作 | — | — | — | — |

判定理由：

- **DR-02** PASS — standby site streams on timeline 7 after pg-a1 became primary; no duplicate replication client names with pg-a1 as primary; standby site streams on timeline 8 after pg-a2 became primary; no duplicate replication client names with pg-a2 as primary; standby site streams on timeline 9 after pg-a3 became primary; no duplicate replication client names with pg-a3 as primary; acknowledged writes lost on the primary site = 0; standby site converged on every row written during the switchovers (476 vs 476)
- **DR-03** PASS — takeover without evidence refused; takeover with evidence the engine contradicts is refused; standby site stays in recovery; standby site DCS configuration unchanged by the refused requests; primary site still accepts writes
- **REC-03** PASS — base backup taken; transactions up to and including the target are present (before,target); the transaction after the target is absent; recovery stopped at the requested target rather than at the end of WAL
- **AUD-01** PASS — the application role cannot delete audit rows (42501 ERROR: permission denied for schema poc   Position: 13); CREATE TABLE recorded as DDL; DROP TABLE recorded as DDL; GRANT recorded as a role change; ALTER ROLE recorded as a role change; every audit line names the role that acted; a value passed as a bind parameter does not appear in the server log
- **PWD-01** PASS — password rejected: too short (ERROR:  password length should match the configured credcheck.password_min_length (12)); password rejected: no digit (ERROR:  password does not contain the configured credcheck.password_min_digit characters (1)); password rejected: digits only (ERROR:  password does not contain the configured credcheck.password_min_upper characters (1)); password rejected: contains the role name (ERROR:  password should not contain username); a compliant password is accepted; the same password cannot be set again; stored verifier is SCRAM-SHA-256; no role stores a non-SCRAM password (0); password_encryption is scram-sha-256; no authentication rule allows md5, clear-text password or trust (0)
- **ALR-01** PASS — TargetDown firing for pg-a1 within 4 min; PostgresProbeFailed firing for pg-a1 within 4 min; Alertmanager received the alerts for pg-a1; TargetDown resolved after pg-a1 returned; PostgresProbeFailed resolved after pg-a1 returned
- **OPS-03** PASS — a reloadable change takes effect on every member without a pending restart; a restart-only change is not in effect before the restart (192MB); after the rolling restart every member runs with the new value; no member left pending a restart; DCS holds the baseline again; every member runs with the baseline again; acknowledged writes lost = 0; never more than one writable node
- **INT-01** PASS — data checksums enabled since initdb; no checksum failure recorded on the primary (0); amcheck B-tree check with heap cross-check passes on 225 indexes; full backup for the repository check; pgBackRest verify finds the repository consistent; reading the corrupted page fails instead of returning data; the server log names the checksum mismatch as the reason; the checksum failure is counted in the statistics (1)

### Phase 5（5 項）

| ID | 標題 | 需求 | 優先 | 最低環境 | 證據上限 | 狀態 | 最新一次 run | 累計 | 本次等級 | 證據 |
|---|---|---|---|---|---|---|---|---|---|---|
| PERF-02 | durability 等級的效能代價對照 | N12 | P0 | L | HOST | 尚未實作 | — | — | — | — |
| SOAK-mini | 兩小時縮短版穩定性觀測 | N12 | P1 | L | HOST | 尚未實作 | — | — | — | — |
| SEC-05 | 機密不外洩掃描 | N6 | P0 | L | LAB | 尚未實作 | — | — | — | — |
| PORT-01 | 離線 bundle 匯出與乾淨引擎載入 | N13 | P0 | L | LAB | 尚未實作 | — | — | — | — |
| PORT-02 | 多主機路徑與憑證分發預演 | N13 | P1 | L | HOST | 尚未實作 | — | — | — | — |

## 5. 關鍵量測

取自各場景最新一次判定的 metrics；完整內容在對應的 result.json。

**VER-04** — `out/runs/20261208-195506-local-min/VER-04/result.json`

- report = 2026-12-08T19-44-45.016167585Z
- blocking = []

**VER-07** — `out/runs/20261208-210003-local-min/VER-07/result.json`

- netem = UNSUPPORTED
- iptables = SUPPORTED
- watchdog = UNSUPPORTED
- engine_mem_available_mb = 7673
- engine_cpus = 6

**HA-03** — `out/runs/20261208-200523-local-min/HA-03/result.json`

- failover_detect_and_promote_s = 34.098
- client_outage_s = 35.017
- writer.rate_per_s = 40
- writer.sent = 3165
- writer.acked = 1970
- writer.errors = 1189
- writer.unknown = 6
- writer.latency_p50_ms = 39.167
- writer.latency_p99_ms = 4804.607
- writer.latency_max_ms = 5935.103
- timeline_before = 1
- timeline_after = 2
- reconciliation.intents = 3165
- reconciliation.acked = 1970
- reconciliation.ack_lost = 0
- reconciliation.unknown_committed = 0
- reconciliation.unknown_absent = 6
- reconciliation.error_present = 0
- reconciliation.phantom = 0
- ledger_sha256 = 13c161d1cd920d186d6b06993494bc2a1e65d760b9165f56d7095937dba44711
- former_primary_rejoin_s = 21.737

**REC-01** — `out/runs/20261208-210003-local-min/REC-01/result.json`

- backup_s = 41.213
- restore_to_ready_s = 21.576
- expected_fingerprint = 5000:3f6aad959e78916ecbd26e1c52c88bcf
- restored_fingerprint = 5000:3f6aad959e78916ecbd26e1c52c88bcf
- backup_label = 20261208-210016F

**OBS-01** — `out/runs/20261208-210003-local-min/OBS-01/result.json`

- targets_total = 12
- targets_down = []
- required_series.patroni_primary = 3
- required_series.patroni_postgres_timeline = 3
- required_series.patroni_dcs_last_seen = 3
- required_series.pg_up = 3
- required_series.pg_stat_archiver_failed_count = 3
- required_series.etcd_server_has_leader = 3
- required_series.pgbackrest_exporter_status = 1
- alerts_firing_steady_state = [4 筆]

**SCH-01** — `out/runs/20261208-195933-local-min/SCH-01/result.json`

- source_columns = 359

**SCH-02** — `out/runs/20261208-195933-local-min/SCH-02/result.json`

- probes = 21

**SCH-03** — `out/runs/20261208-195933-local-min/SCH-03/result.json`

- cases = 15

**SCH-06** — `out/runs/20261208-195933-local-min/SCH-06/result.json`

- rejected_slots = 5

**DAT-01** — `out/runs/20261208-195933-local-min/DAT-01/result.json`

- one_writer_ms = 33326
- four_writers_ms = 14181
- total_rows = 1007888

**DAT-03** — `out/runs/20261208-195933-local-min/DAT-03/result.json`

- full_comparison_ms = 4157
- tables_compared = 16

**DAT-08** — `out/runs/20261208-195933-local-min/DAT-08/result.json`

- reset_rounds = 6

**JBN-01** — `out/runs/20261208-195933-local-min/JBN-01/result.json`

- slim_bytes = 173
- envelope_bytes = 884

**JBN-04** — `out/runs/20261208-195933-local-min/JBN-04/result.json`

- cohorts = 4
- scale_customers = 1000

**JBN-07** — `out/runs/20261208-195933-local-min/JBN-07/result.json`

- small_document_bytes = 173
- large_document_bytes = 11167
- wal_bytes_one_key_of_a_small_document = 7816
- wal_bytes_three_keys_of_a_small_document = 2608
- wal_bytes_one_key_of_a_large_document = 15536

**JBN-11** — `out/runs/20261208-195933-local-min/JBN-11/result.json`

- states_described = 5

**JBN-12** — `out/runs/20261208-195933-local-min/JBN-12/result.json`

- different_keys_ms = 5578
- same_key_ms = 5717
- different_customers_ms = 2773
- version_conflicts = 24
- lock_waits_observed = 273

**JBN-15** — `out/runs/20261208-195933-local-min/JBN-15/result.json`

- refused_documents = 11

**IDX-01** — `out/runs/20261208-195933-local-min/IDX-01/result.json`

- in_place_updates_without_index = 15
- in_place_updates_with_index = 0
- document_index_bytes = 1122304

**IDX-03** — `out/runs/20261208-195933-local-min/IDX-03/result.json`

- range_used_the_index = true

**MDL-02** — `out/runs/20261208-195933-local-min/MDL-02/result.json`

- slim_document_bytes_average = 530
- envelope_document_bytes_average = 845

**I18N-01** — `out/runs/20261208-195933-local-min/I18N-01/result.json`

- sample_size = 15

**TXN-01** — `out/runs/20261208-195933-local-min/TXN-01/result.json`

- break_points_tested = 4

**TXN-02** — `out/runs/20261208-195933-local-min/TXN-02/result.json`

- senders = 6

**TXN-03** — `out/runs/20261208-195933-local-min/TXN-03/result.json`

- unknown_outcomes = 3
- unknown_committed = 2
- unknown_absent = 1

**PART-01** — `out/runs/20261208-195933-local-min/PART-01/result.json`

- partitions_read_for_one_month = 1

**SEC-02** — `out/runs/20261208-195933-local-min/SEC-02/result.json`

- direct_writes_refused = 9

**CLI-06** — `out/runs/20261208-201625-local-min/CLI-06/result.json`

- rounds = 200
- standby = pg-a1
- immediate_read_misses = 18
- misses_after_replay_barrier = 0
- barrier_wait_max_ms = 62
- paused_replay_visible_before_resume = 0
- paused_replay_barrier_wait_ms = 1

**HA-05** — `out/runs/20261208-200732-local-min/HA-05/result.json`

- ssn_before = ANY 1 ("pg-a1","pg-a2")
- ssn_during = ANY 1 ("pg-a1")
- ssn_adjust_s = 13.812
- acks_while_one_candidate = 867
- ssn_after = ANY 1 ("pg-a1","pg-a2")
- writer.rate_per_s = 30
- writer.sent = 2525
- writer.acked = 2525
- writer.errors = 0
- writer.unknown = 0
- writer.latency_p50_ms = 102.335
- writer.latency_p99_ms = 2641.919
- writer.latency_max_ms = 4427.775
- reconciliation.intents = 2525
- reconciliation.acked = 2525
- reconciliation.ack_lost = 0
- reconciliation.unknown_committed = 0
- reconciliation.unknown_absent = 0
- reconciliation.error_present = 0
- reconciliation.phantom = 0
- max_writable_nodes = 1
- ledger_sha256 = 40c56dd91fb651315f9b7dbffd55fef93e2afa1f0ab8b51fa38bef2bf45a1c0b

**HA-06** — `out/runs/20261208-200917-local-min/HA-06/result.json`

- acks_without_any_standby = 0
- write_resume_after_standby_start_s = 31.919
- writer.rate_per_s = 20
- writer.sent = 2567
- writer.acked = 1182
- writer.errors = 1377
- writer.unknown = 8
- writer.latency_p50_ms = 246.399
- writer.latency_p99_ms = 4972.543
- writer.latency_max_ms = 15204.351
- reconciliation.intents = 2567
- reconciliation.acked = 1182
- reconciliation.ack_lost = 0
- reconciliation.unknown_committed = 8
- reconciliation.unknown_absent = 0
- reconciliation.error_present = 0
- reconciliation.phantom = 0
- max_writable_nodes = 1
- ledger_sha256 = 09872d735696e7a31053707d0acb5a6175e30dde9369bc79395e3f18858655e9

**HA-09** — `out/runs/20261208-201155-local-min/HA-09/result.json`

- rejoin_s = 166.302
- direct_write_probes_answered = 1
- direct_writes_accepted_on_former_primary = 0
- pg_rewind_observed = true
- marker_visible_on_former_primary = 1
- writer.rate_per_s = 20
- writer.sent = 4216
- writer.acked = 3699
- writer.errors = 513
- writer.unknown = 4
- writer.latency_p50_ms = 517.631
- writer.latency_p99_ms = 3549.183
- writer.latency_max_ms = 5001.215
- reconciliation.intents = 4216
- reconciliation.acked = 3699
- reconciliation.ack_lost = 0
- reconciliation.unknown_committed = 1
- reconciliation.unknown_absent = 3
- reconciliation.error_present = 0
- reconciliation.phantom = 0
- max_writable_nodes = 1
- ledger_sha256 = 9d4237870aa19bb140f391eee87dc563bc35603b13fcece41d7bb45a441a9472

**NET-01** — `out/runs/20261208-202136-local-min/NET-01/result.json`

- watchdog_device_present = false

**NET-04** — `out/runs/20261208-202157-local-min/NET-04/result.json`

- acks_after_quorum_loss_plus_45s = 0
- acks_during_outage = 301
- writer.rate_per_s = 20
- writer.sent = 2880
- writer.acked = 820
- writer.errors = 2059
- writer.unknown = 1
- writer.latency_p50_ms = 22.095
- writer.latency_p99_ms = 4644.863
- writer.latency_max_ms = 5365.759
- reconciliation.intents = 2880
- reconciliation.acked = 820
- reconciliation.ack_lost = 0
- reconciliation.unknown_committed = 0
- reconciliation.unknown_absent = 1
- reconciliation.error_present = 0
- reconciliation.phantom = 0
- max_writable_nodes = 1
- ledger_sha256 = 0854f6d34234ca1e547d5230cfa7ab7bce8e14137170fe094fec2b84257c33dd

**NET-05** — `out/runs/20261208-202450-local-min/NET-05/result.json`

- acks_after_quorum_loss_plus_45s = 603
- acks_during_outage = 1500
- writer.rate_per_s = 20
- writer.sent = 2496
- writer.acked = 2496
- writer.errors = 0
- writer.unknown = 0
- writer.latency_p50_ms = 256.511
- writer.latency_p99_ms = 793.087
- writer.latency_max_ms = 1414.143
- reconciliation.intents = 2496
- reconciliation.acked = 2496
- reconciliation.ack_lost = 0
- reconciliation.unknown_committed = 0
- reconciliation.unknown_absent = 0
- reconciliation.error_present = 0
- reconciliation.phantom = 0
- max_writable_nodes = 1
- ledger_sha256 = 37d95bb57287fb5f22b66e54c70659e7017d9793a5910ac38ea96bcb433ad03e

**RES-04** — `out/runs/20261208-201815-local-min/RES-04/result.json`

- max_connections = 200
- superuser_reserved_connections = 3
- connection_beyond_budget = 53300 FATAL: too many connections for role "ecif_app"
- app_sessions_seen_by_monitor = 10

**RES-05** — `out/runs/20261208-201846-local-min/RES-05/result.json`

- archiver_before.archived_count = 4
- archiver_before.failed_count = 0
- archiver_before.last_archived_wal = 00000005000000000000002E
- archiver_before.last_failed_wal = 
- archiver_before.wal_files = 33
- archiver_before.current_wal = 00000005000000000000002F
- archiver_during.archived_count = 4
- archiver_during.failed_count = 15
- archiver_during.last_archived_wal = 00000005000000000000002E
- archiver_during.last_failed_wal = 00000005000000000000002F
- archiver_during.wal_files = 36
- archiver_during.current_wal = 000000050000000000000036
- acks_during_outage = 1891
- backlog_drained_s = 16.423
- archiver_after.archived_count = 12
- archiver_after.failed_count = 16
- archiver_after.last_archived_wal = 000000050000000000000036
- archiver_after.last_failed_wal = 00000005000000000000002F
- archiver_after.wal_files = 37
- archiver_after.current_wal = 000000050000000000000037
- writer.rate_per_s = 20
- writer.sent = 2723
- writer.acked = 2723
- writer.errors = 0
- writer.unknown = 0
- writer.latency_p50_ms = 310.783
- writer.latency_p99_ms = 2785.279
- writer.latency_max_ms = 3969.023
- reconciliation.intents = 2723
- reconciliation.acked = 2723
- reconciliation.ack_lost = 0
- reconciliation.unknown_committed = 0
- reconciliation.unknown_absent = 0
- reconciliation.error_present = 0
- reconciliation.phantom = 0
- max_writable_nodes = 1
- ledger_sha256 = 09b158ed18b8fe267e7f90777a83626760d5d37608e59d7ba7a3179984a5d9a3

**DR-02** — `out/runs/20261208-203312-local-min/DR-02/result.json`

- writer.rate_per_s = 10
- writer.sent = 480
- writer.acked = 476
- writer.errors = 0
- writer.unknown = 4
- writer.latency_p50_ms = 19.215
- writer.latency_p99_ms = 3426.303
- writer.latency_max_ms = 3926.015
- reconciliation.intents = 480
- reconciliation.acked = 476
- reconciliation.ack_lost = 0
- reconciliation.unknown_committed = 0
- reconciliation.unknown_absent = 4
- reconciliation.error_present = 0
- reconciliation.phantom = 0
- max_writable_nodes = 1
- ledger_sha256 = 391c1791cdf4b81d8065f77f343fb5be10d6530ac5a82b6e8212873bfee51eb1
- rows_primary_site = 476
- rows_standby_site = 476

**DR-03** — `out/runs/20261208-203436-local-min/DR-03/result.json`

- takeover_without_evidence = REFUSED no fencing evidence for site a; unreachability is not evidence
- takeover_with_unverifiable_evidence = REFUSED fencing evidence does not hold: [etcd-a1 is running again, etcd-a2 is running again, etcd-a3 is running again, pg-a1 is running again, pg-a2 is running again, pg-a3 is running again, repo-a is running again]
- standby_leader_in_recovery = t

**REC-03** — `out/runs/20261208-194123-local-min/REC-03/result.json`

- recovery_target_time = 2026-12-08 19:42:13.949889+00
- restore_to_ready_s = 47.274
- restored_tags = before,target
- recovery_stop = 2026-12-08 19:43:15.129 UTC [36] LOG:  recovery stopping before commit of transaction 2494, time 2026-12-08 19:42:23.031267+00
2026-12-08 19:43:15.129 UTC [36] LOG:  last completed transaction was at log time 2026-12-08 19:42:13.949889+00

**AUD-01** — `out/runs/20261208-192710-local-min/AUD-01/result.json`

- app_deletes_audit_rows = 42501 ERROR: permission denied for schema poc
  Position: 13

**ALR-01** — `out/runs/20261208-202740-local-min/ALR-01/result.json`

- TargetDown_firing_after_s = 126
- PostgresProbeFailed_firing_after_s = 151
- TargetDown_resolved_after_s = 19
- PostgresProbeFailed_resolved_after_s = 24

**OPS-03** — `out/runs/20261208-193259-local-min/OPS-03/result.json`

- baseline = log_min_duration_statement=1000, shared_buffers=192MB
- writer.rate_per_s = 10
- writer.sent = 1794
- writer.acked = 1599
- writer.errors = 190
- writer.unknown = 5
- writer.latency_p50_ms = 438.783
- writer.latency_p99_ms = 4538.367
- writer.latency_max_ms = 7229.439
- reconciliation.intents = 1794
- reconciliation.acked = 1599
- reconciliation.ack_lost = 0
- reconciliation.unknown_committed = 1
- reconciliation.unknown_absent = 4
- reconciliation.error_present = 0
- reconciliation.phantom = 0
- max_writable_nodes = 1
- ledger_sha256 = 998421bf51ac2e36d895f299d248fcd0e9d247e0542fe6935b7d0d441c7c709a

**INT-01** — `out/runs/20261208-193844-local-min/INT-01/result.json`

- restore_to_ready_s = 96.602
- corrupted_table = ecif.ecif_cust_attr
- rows_before_corruption = 1000
- read_after_corruption = ERROR:  invalid page in block 0 of relation "base/16386/16844"
- checksum_failures_on_copy = 1

## 6. BLOCKED 與環境限制

環境探測來源：`out/doctor/doctor-2026-12-08T15-52-23.731846718Z.json`，探測時間 2026-12-08T15:52:16.919138704Z，inventory local-min。

| 環境事實 | 值 |
|---|---|
| engine_cpus | 6 |
| engine_mem_available_mb | 6707 |
| engine_memory_mb | 11966 |
| engine_os | Docker Desktop |
| kernel | 5.15.153.1-microsoft-standard-WSL2 |

以下能力在本環境不可用。受其影響的場景即使從未執行，也不得以「未測出問題」解讀。

| 探測項 | 狀態 | 細節 |
|---|---|---|
| kernel capability: netem | UNSUPPORTED | Error: Specified qdisc kind is unknown. |
| kernel capability: watchdog | UNSUPPORTED | ls: cannot access '/dev/watchdog*': No such file or directory |

### 6.1 判定為 BLOCKED 的場景

| 場景 | 需求 | 原因 | 證據 |
|---|---|---|---|
| NET-01 | N2 | no watchdog device on this Docker engine; fencing of an isolated primary can only be demonstrated on hosts with a watchdog (inventory evidence grade HOST) | `out/runs/20261208-202136-local-min/NET-01/result.json` |

### 6.2 需要獨立機器才能執行的場景

這些場景的斷言依賴本機無法提供的能力，在本輪的本機環境中不具備執行條件。

- **NET-01** primary 失去 DCS 後的自動隔離（需求 N2，狀態 BLOCKED）
- **DR-05** 受控跨站接管與同步 canary（需求 N3，狀態 尚未實作）

## 7. 授權與 CVE 摘要

來源：`out/licenses/2026-12-08T19-44-45.016167585Z/license-report.json`

| 項目 | 值 |
|---|---|
| 選用元件授權已由實際 LICENSE 檔確認 | 15 / 15 |
| Java 相依（含遞移） | 19 |
| Java 相依中非 A 級 | 0 |
| pgpoc/harness:poc 無修補 | 2 |
| pgpoc/pgbouncer:poc 可修補 | 0 |
| pgpoc/pg-node:pg18 無修補 | 97 |
| pgpoc/repo:poc 可修補 | 2 |
| pgpoc/tools:poc 可修補 | 0 |
| pgpoc/harness:poc 可修補 | 2 |
| pgpoc/pg-node:pg18 可修補 | 0 |
| pgpoc/pgbouncer:poc 無修補 | 56 |
| pgpoc/repo:poc 無修補 | 59 |
| pgpoc/tools:poc 無修補 | 47 |
| 閘門阻擋項 | 0 |

## 8. Oracle 缺口與支援性分析

以下兩份報告獨立維護，本報告只連結不複製，避免兩邊內容分歧。

- [docs/oracle-gap.md](../../../docs/oracle-gap.md)：Oracle 功能逐項對照、缺口程度，以及每項是否有本 POC 場景驗證。
- [docs/support-analysis.md](../../../docs/support-analysis.md)：PostgreSQL 支援年限與各元件的維護風險、社群與商業支援選項、升級與風險監測建議。
- [catalog/requirements.csv](../../../catalog/requirements.csv)、[catalog/scenarios.csv](../../../catalog/scenarios.csv)：本報告的追溯來源。

## 9. LAB 與 HOST 證據等級的區分

- **LAB**：在本機容器環境取得的證據。足以證明機制正確（選主會發生、同步確認會擋下寫入、還原的資料一致），但引擎資源與其他容器共用、檔案系統與網路行為皆非真實主機，因此不足以支持主機級的 RTO、RPO、效能、容量與隔離結論。
- **HOST**：在獨立機器取得的證據。
- 場景的 `max_evidence_grade` 欄說明其結論最終需要哪一級。標 HOST 的場景即使在本機重複通過，仍只記為「機制已驗證、待 HOST」，不計入已完成。
- 需要真實 fencing（watchdog）的場景在缺少該能力的環境中一律判定 BLOCKED，不以容器停止或 TCP 斷線代替。

