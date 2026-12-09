# Runbook：`local-min` 站點 A 建置、驗證與拆除

本文只收錄在本機（Docker Desktop／WSL2，6 vCPU／12 GB）實際執行並成功的命令與觀察值，日期 2026-12-08。所有命令在專案根目錄以 Git Bash 執行（PowerShell 改用 `.\poc.cmd`）。

## 1. 建置

| 步驟 | 命令 | 實測 |
|---|---|---|
| 編譯 CLI | `./gradlew shadowJar` | 約 10 秒 |
| 建置映像 | `./poc images build` | pg-node 首次約 5 分鐘（PGDG 套件），快取後秒級；harness 在容器內編譯約 7 分鐘；完成後 digest 寫回 `versions.lock.yaml` 的 `built_images` |
| 環境檢查 | `./poc doctor` | 可用記憶體 7.9 GB；`netem` 不支援、`watchdog` 不存在、`iptables` 支援；證據在 `out/doctor/` |
| 授權閘門 | `./poc licenses check` | 讀取映像內實際 LICENSE／copyright 檔、Java SBOM 閘門、Syft SBOM、Trivy；報告在 `out/licenses/<時間>/` |

## 2. 部署站點 A

```bash
./poc cluster up --site a
```

依序完成（實測總計約 4–5 分鐘）：

1. 建立網路（site-a／site-b／wan／mgmt／client）並把 harness 掛上 client 網路。
2. tools 容器產生私有 CA、各節點憑證（含 PKCS#8 金鑰與 PG 節點專用的無 CN etcd client 憑證）與隨機憑證密碼，存於具名 volume。
3. etcd 三成員（mTLS client／peer）健康後建立 root 與 patroni 使用者（僅 `/service/` 前綴讀寫）並啟用 auth。
4. 三個 PG 節點同時啟動，Patroni 自行選主；約 50–70 秒達到 1 leader＋2 `quorum_standby`。
5. 建立 `ecif` 資料庫與 `ecif_monitor`（密碼以明文經 TLS 送出，但該交易關閉 pgaudit、statement 日誌與 pg_stat_statements 的 utility 追蹤，使 credcheck 仍能檢查政策而密碼不落入日誌）。
6. repo-a 啟動 → `stanza-create`（重試直到搶到 archive lock）→ `pgbackrest check` 確認 WAL 歸檔成功。
7. 依 inventory 記憶體寫入 DCS 動態參數（shared_buffers 192MB 等）並以「副本先、leader 後」滾動重啟。
8. 產生 scrape targets 與 exporter 認證，同步到設定 volume，啟動 Prometheus／Alertmanager／postgres_exporter。

```bash
./poc cluster status          # 容器狀態、Patroni 成員、etcd 健康
./poc db migrate              # Flyway V001–V008，並設定四個登入角色密碼
./poc dataset generate --scale oracle --comparison-models
./poc dataset load     --scale oracle --comparison-models   # 39,300 列，經 ecif_loader
./poc dataset verify   --scale oracle --comparison-models   # 16 表語意 hash 一致，經 ecif_ro
```

## 3. 驗證場景（Phase 1）

```bash
./poc run --scenario OBS-01,SEC-01,REC-01,HA-03
```

| 場景 | 實測結果 |
|---|---|
| OBS-01 | 12 個 target 全 up；規則單元測試在實際部署的規則檔上通過 |
| SEC-01 | 明文被 `hostnossl reject` 拒絕、陌生 CA 與主機名不符被拒、Patroni 變更類 API 無 client 憑證 403／無帳密 401、etcd 無憑證或無帳密被拒、pgBackRest 未列名憑證 `access denied` |
| REC-01 | 從 standby 取全量加密備份，還原到只連 repo 的隔離實例，5,000 列指紋一致 |
| HA-03 | 40 TPS open-loop 下 kill primary：約 30 秒完成選主、client 中斷約 40 秒、ACK 遺失 0、舊主約 60–80 秒後以 replica 重回 |

證據：`out/runs/<runId>/<場景>/`（`result.json`、`ledger.jsonl` 與其 SHA-256、成員狀態、時間軸）。

### 可重複性（Phase 1 Exit）

```bash
./poc cycle --count 3 --scenario HA-03,REC-01,SEC-01,OBS-01 --confirm
```

每輪：destroy → up（約 6 分鐘）→ Flyway → 載入並核對 oracle 資料集 → 四個場景。實測三輪 12/12 PASS，`consistent: true`；HA-03 的選主耗時依序 33.7、29.4、40.8 秒，client 端中斷依序 33.7、36.9、47.5 秒（LAB 數值，僅供機制佐證）。摘要寫在 `out/cycles/`。

## 4. 故障殘留清除與拆除

```bash
./poc recover                    # 依 undo 記錄還原所有未復原的故障
./poc cluster destroy --confirm  # 刪除容器、資料 volume、網路；清空憑證與密碼 volume
```

## 5. 已踩過且已在程式中處理的問題

| 現象 | 根因 | 處置 |
|---|---|---|
| Patroni 啟動即退出：`Can not find suitable configuration of distributed configuration store` | PGDG 的 patroni 套件把 etcd 客戶端列為多選一相依，apt 以 python3-consul 滿足，未裝 python3-etcd | pg-node 映像顯式安裝 `python3-etcd` |
| Patroni 反覆 `CommonName of client sending a request against gateway will be ignored` | etcd 開啟 auth 後拒絕經 gRPC gateway 且憑證帶 CN 的請求；Patroni 走 gateway | PG 節點另發無 CN 的 client-only 憑證給 etcd 使用，身分改由 etcd 帳密決定 |
| `PATCH /config` 回 403 `client certificate required` | Patroni `verify_client: optional` 對變更類端點要求 client 憑證 | harness 以自己的憑證（PKCS#8 金鑰）＋ basic auth 呼叫 |
| `ALTER ROLE ... PASSWORD 'SCRAM-...'` 失敗：`password type is not a plain text` | credcheck 預設拒絕預先雜湊的密碼 | 以明文設定，但在該交易內關閉所有會記錄語句的機制 |
| archive-push `access denied` | `tls-server-auth` 的值是「一個 CN＝stanza 清單」，多個 CN 不能用逗號串接 | 每個 client CN 各寫一行 |
| stanza-create `unable to acquire lock` | 節點不斷重試 archive-push 並持有 archive lock | stanza-create 重試直到成功 |
| 重新部署監控後 Prometheus 讀不到設定檔 | 同步設定時刪除並重建子目錄，已掛載的 volume subpath 仍指向舊目錄 | 只刪檔案、保留目錄 |
| 首次 JDBC 登入逾時 | 冷 JVM 的 TLS＋SCRAM 首次握手約 3 秒 | `loginTimeout=15`、`connectTimeout=5` |
| HA-03 故障後吞吐異常低落 | 量測工具在持有 DB 連線時寫 ledger（每筆 fsync＋全域鎖） | 先歸還連線再記錄結果；ledger 改 group commit（語意仍是落盤後才返回） |
| 故障切換時 Patroni 記錄 `Can not fetch local timeline and lsn from replication connection`、`Local timeline=None` | Patroni 以 TCP 連 `localhost` 建本機複寫連線，verify-full 下節點憑證不含 `localhost` | `use_unix_socket_repl: true`，pg_hba 加 `local replication replicator scram-sha-256`；重新部署後三節點此錯誤皆為 0 |
| HA-09 第一次例外「找不到 primary」 | Patroni 取得鎖即回報 leader，PostgreSQL 仍在 promote 的 redo（約 4 秒） | 場景在可寫 primary 出現前重試；屬量測瑕疵 |
| SCH-01 第一次 FAIL：11 欄型別不符 | 欄位對照 catalog 仍寫不帶時區，資料庫作業時間欄為 `timestamptz` | 修正 catalog（同類 5 欄早已是 `timestamptz`）；重跑 PASS |
| 授權閘門：harness 有 12 個 Go 標準函式庫 CVE | Temurin 基底映像夾帶的 `/usr/bin/pebble`（不屬任何套件、未使用） | 建置時刪除；buildx／compose 的 4 個 CVE 以理由豁免（見 `licenses/cve-waivers.yaml`） |
| 映像建置偶發 `Some index files failed to download` | Ubuntu 套件鏡像暫時失敗 | harness 映像設定 apt 重試 5 次；`images build` 每建好一個就寫回 digest |
| Debian `libzstd1` 有已修補版本 | 鎖定的 Debian 基底 digest 早於安全更新 | 各映像建置時套用 `apt-get upgrade`；作業系統套件版本因此隨建置日浮動，逐次記錄於 SBOM |

| 密碼政策基線 | credcheck 實測：superuser 同樣受檢、重用歷史有效；`password_contain_username` 需設 `on` 才擋含名稱的密碼 | 基線寫入 Patroni bootstrap 參數；產生的服務密碼保證含大小寫與數字；已是現行密碼就不重設（否則重複 `db migrate` 會被重用限制擋下） |
| INT-01 第一次 FAIL | 損毀確實被偵測（`invalid page`、計數 +1），但「checksum 不符」只寫在伺服器日誌 | 斷言改為客戶端錯誤＋伺服器日誌＋計數三者；屬量測瑕疵 |
| REC-03 第一次 FAIL：`invalid option '--target-inclusive=y'` | pgBackRest 預設即 inclusive，對應選項是 `--target-exclusive` | 移除該選項；屬量測瑕疵 |

| 10 萬戶 `dataset verify` 失敗：`Read timed out` | 全表語意 hash 是數分鐘的批次查詢；`ecif_ro` 角色預設 `statement_timeout=60s`，JDBC `socketTimeout=30s` | 只在核對用的 session 放寬（`set statement_timeout='30min'`、socket 逾時 30 分鐘）；一般與負載連線維持 30 秒以利故障偵測 |

10 萬戶實測（全新部署）：`JAVA_OPTS=-Xmx3g ./poc dataset generate|load|verify --scale 100k`，1,007,888 列 COPY 進 quorum 同步叢集 129.6 秒，核對約 3.5 分鐘，14 張表 hash 全數一致。

## 6. 站點 B（DR standby cluster）

```bash
./poc cluster up --site b      # 或不帶 --site 一次部署兩站
```

1. 在站點 A 的 DCS 宣告永久 physical slot `ecif_dr_b`（Patroni 會在 A 每個成員維護它，A 內部故障切換後仍存在）。
2. 站點 B 的 entrypoint 由 `PGPOC_STANDBY_HOSTS` 產生 `standby_cluster` 設定（Patroni 設定目錄合併）；standby leader 以 basebackup 自站點 A 建立，缺口自 repo-a 以 `archive-get` 補。
3. 實測：pg-b1 為 `standby_leader`、經 `ecif_dr_b` 串流，pg-b2 串接複寫；`docker exec pg-b1 pgbackrest --stanza=ecif info` 可讀 repo-a。

受控接管：`./poc dr fence --site a --confirm` 產生隔離證據，`./poc dr takeover --site b --evidence <檔案>` 驗證證據（並以引擎即時狀態複核）後才移除 standby_cluster，並要求站內同步 canary 通過。沒有證據或證據與引擎狀態矛盾時拒絕，且不修改 DCS。
