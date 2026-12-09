# 社群版 PostgreSQL 生產導入可行性 POC

以同一組映像＋一份 inventory，在本機 Docker 或獨立機器上部署 ECIF 生產參考架構（PostgreSQL 18＋Patroni＋etcd＋pgBackRest＋PgBouncer＋Prometheus），並以可重複執行的場景驗證功能與非功能需求。

## 前置需求

- Docker Engine（本機可用 Docker Desktop／WSL2），含 compose 與 buildx 外掛
- 僅在開發 CLI 時需要 JDK 25 與 Gradle wrapper；執行一律在 harness 容器內

## 快速開始（本機 `local-min`）

```powershell
.\gradlew.bat shadowJar            # 開發時：主機端編譯的 jar 會優先於映像內建 jar
.\poc.cmd images build             # 依 versions.lock.yaml 建置 pg-node／repo／pgbouncer／tools／harness
.\poc.cmd doctor                   # 工具鏈、可用記憶體、netem／iptables／watchdog 能力探測
.\poc.cmd licenses check           # 授權確認（實際 LICENSE 檔）、Java 相依閘門、SBOM、CVE
.\poc.cmd cluster up --site a      # 憑證、etcd（TLS＋auth）、Patroni（quorum strict）、pgBackRest
.\poc.cmd cluster status
.\poc.cmd db migrate               # Flyway migration＋登入角色密碼
.\poc.cmd dataset generate --scale oracle --comparison-models   # 亦可 --scale 100k（需 JAVA_OPTS=-Xmx3g）
.\poc.cmd dataset load     --scale oracle --comparison-models
.\poc.cmd dataset verify   --scale oracle --comparison-models
.\poc.cmd run --scenario HA-03,REC-01,SEC-01,OBS-01
.\poc.cmd run --suite functional   # 也有 local-ha、recovery、security、ops
.\poc.cmd recover                  # 清除殘留的故障注入
.\poc.cmd cycle --count 3 --scenario HA-03,REC-01,SEC-01,OBS-01 --confirm   # destroy→up→載入→場景，連跑比對一致性
.\poc.cmd report                   # 覆蓋矩陣、場景明細、導入判定（out/reports/）
.\poc.cmd cluster destroy --confirm
```

Linux／macOS／Git Bash 改用 `./poc`。實際執行紀錄與排錯經驗見 [runbooks/local-min-bringup.md](runbooks/local-min-bringup.md)。

## 目錄

| 路徑 | 內容 |
|---|---|
| `versions.lock.yaml` | 映像 digest、Debian 套件版本、二進位檔 checksum；`built_images` 由 `images build` 寫回 |
| `licenses/` | 授權政策（A／B／C）、CVE 豁免清單 |
| `inventory/` | 部署描述；換 inventory 即換環境 |
| `infra/images/` | 五個映像的 Dockerfile 與 entrypoint |
| `infra/compose/` | 每節點一個 compose project 的靜態 compose 檔 |
| `infra/monitoring/` | Prometheus、告警規則與規則測試、Alertmanager |
| `db/migration/` | Flyway migration |
| `catalog/` | 需求、場景、欄位對應（追溯的唯一來源） |
| `docs/` | 實作計畫、Oracle 功能缺口表、支援性分析 |
| `runbooks/` | 由實際執行過的命令整理的操作手冊 |
| `src/main/java/poc/` | 控制 CLI（`cli`、`inventory`、`infra`、`db`、`datagen`、`workload`、`ledger`、`fault`、`scenario`） |
| `out/` | 產物：run 證據、doctor／授權報告（不進版控） |

## 目前狀態（2026-12-08，`local-min`，LAB 等級）

- 67 個本輪場景：48 個已實作並在叢集上實跑，47 PASS、1 BLOCKED（NET-01：本機無 watchdog）、0 FAIL，無硬性安全反例；19 個尚未實作（CLI-02、POOL-01、NET-07、RES-01、DR-05、DR-08、REC-04、ENC-01、ENC-02、BKP-01、OPS-01、OPS-02、UPG-01、VER-08、PERF-02、SOAK-mini、SEC-05、PORT-01、PORT-02）。
- 導入判定：INCONCLUSIVE（未完成項目與僅 LAB 等級的項目都不允許給 GO）。
- 每個已實作場景的最新一次判定都跑在目前 `versions.lock.yaml` 記錄的映像上。
- 可重複性：destroy→up 連續 3 輪，HA-03／REC-01／SEC-01／OBS-01 判定一致。
- 10 萬戶資料：1,007,888 列在 HA 叢集上載入 129.6 秒，14 張表語意 hash 全數一致（`out/datasets/`）。
- 授權閘門通過：15 個選用元件以實際授權文字確認、19 個 Java 相依皆 A 級；6 筆附理由與複審日的 CVE 豁免（`licenses/cve-waivers.yaml`）。
- 報告以 `poc report` 由實際證據產生，輸出在 `out/reports/`。

## 證據等級

`local-min` 的結果一律標為 `LAB`，只能支持「機制」層級的結論；主機級 HA、fencing、效能與容量結論需以 `HOST` 等級在獨立機器上重跑。
